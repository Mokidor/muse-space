"""Run the actual release DiagnosticSync bytecode with a simulated document provider and scheduler."""
from pathlib import Path
import tempfile, subprocess, os
root = Path(__file__).resolve().parents[1]
classes = root / "app/build/tmp/kotlin-classes/release"
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))
stdlib = sorted((cache/"caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib").glob("*/*/kotlin-stdlib-[0-9]*.jar"))[-1]
host = "top.niunaijun.blackboxa.view.main."
fixtures = {
"android.net.Uri": """public record Uri(String value) {
 public static Uri parse(String value){return new Uri(value);}
 public String getScheme(){return value.split(":")[0];}
 public String toString(){return value;}
}""",
"android.provider.DocumentsContract": """public class DocumentsContract {
 public static boolean isDocumentUri(Context c, Uri uri){return uri.value().contains("/document/");}
}""",
"android.content.UriPermission": """public record UriPermission(Uri uri){
 public Uri getUri(){return uri;}
 public boolean isWritePermission(){return true;}
}""",
"android.content.ComponentName": "public record ComponentName(Context ctx, Class<?> type){}",
"android.content.ContentResolver": """public class ContentResolver {
 public List<UriPermission> grants=new ArrayList<>();
 public int writes;
 public boolean offline, refuse;
 public ByteArrayOutputStream output;
 public List<UriPermission> getPersistedUriPermissions(){return grants;}
 public void takePersistableUriPermission(Uri uri,int mode){
   assert mode==2;
   if(!refuse)grants.add(new UriPermission(uri));
 }
 public void releasePersistableUriPermission(Uri uri,int mode){
   assert mode==2;
   grants.remove(new UriPermission(uri));
 }
 public OutputStream openOutputStream(Uri uri,String mode) throws IOException {
   assert grants.contains(new UriPermission(uri)) && mode.equals("wt");
   if(offline)throw new IOException();
   writes++;
   return output=new ByteArrayOutputStream();
 }
}""",
"android.content.Context": """public class Context {
 public ContentResolver resolver=new ContentResolver();
 public JobScheduler scheduler=new JobScheduler();
 public ContentResolver getContentResolver(){return resolver;}
 public File getNoBackupFilesDir(){return new File(".");}
 public <T>T getSystemService(Class<T> type){return type.cast(scheduler);}
}""",
"android.app.job.JobService":"public class JobService extends Context {}",
"android.app.job.JobParameters":"public class JobParameters {}",
"android.app.job.JobInfo":"""public class JobInfo {
 public static class Builder {
   long interval;boolean persisted;
   public Builder(int id,ComponentName n){assert id==1 && n.type().getSimpleName().equals("DiagnosticJob");}
   public Builder setPeriodic(long period){interval=period;return this;}
   public Builder setPersisted(boolean value){persisted=value;return this;}
   public JobInfo build(){assert persisted && interval==900000;return new JobInfo();}
 }
}""",
"android.app.job.JobScheduler":"""public class JobScheduler {
 public JobInfo pending;
 public boolean reject;
 public JobScheduler forNamespace(String name){assert name.equals("muse-diagnostics");return this;}
 public JobInfo getPendingJob(int id){assert id==1;return pending;}
 public int schedule(JobInfo job){if(reject)return 0;pending=job;return 1;}
 public void cancel(int id){assert id==1;pending=null;}
}""",
"android.util.AtomicFile":"""public record AtomicFile(File file){
 public FileInputStream openRead() throws IOException{return new FileInputStream(file);}
 public FileOutputStream startWrite() throws IOException{return new FileOutputStream(file);}
 public void finishWrite(FileOutputStream out)throws IOException{out.close();}
 public void failWrite(FileOutputStream out)throws IOException{out.close();delete();}
 public void delete(){file.delete();}
}""",
"android.os.Build":"public class Build { public static class VERSION{public static int SDK_INT=34;} }",
"androidx.core.app.NotificationManagerCompat":"""public class NotificationManagerCompat {
 public static NotificationManagerCompat from(Context ctx){return new NotificationManagerCompat();}
 public boolean areNotificationsEnabled(){return true;}
}""",
"top.niunaijun.blackboxa.app.AppManager":"""public class AppManager {
 public static BlackBoxLoader getMBlackBoxLoader(){return new BlackBoxLoader();}
}""",
host+"BlackBoxLoader":"public class BlackBoxLoader {public boolean daemonEnable(){return false;}}",
host+"SpaceSessions":"""public class SpaceSessions {
 public static final SpaceSessions INSTANCE=new SpaceSessions();
 public String events="task_missing";
 public String reportForHelp(){return events;}
}""",
"top.niunaijun.blackbox.core.system.notification.NotificationChecks":"""public class NotificationChecks {
 public static String diagnostics(Context c){return "resume_bound";}
}""",
host+"TestSync":"""public class TestSync {
 static DiagnosticSync sync=DiagnosticSync.INSTANCE;
 static Context ctx=new Context();
 static Uri uri=Uri.parse("content://private/document/SECRET");
 static void refused(Uri dest){
   try{sync.enable(ctx,dest);throw new AssertionError();}catch(Exception expected){}
 }
 public static void main(String[] args){
   var cr=ctx.resolver;
   sync.update(ctx,()->false);
   assert !sync.updateNow(ctx);
   assert !sync.enabled(ctx) && cr.writes==0 && ctx.scheduler.pending==null;
   refused(Uri.parse("file:///document/SECRET"));
   refused(Uri.parse("content://private/tree/SECRET"));
   cr.refuse=true;refused(uri);cr.refuse=false;
   assert !sync.enabled(ctx) && cr.writes==0 && cr.grants.isEmpty();
   System.out.println("PASS default off, document scope and grant required");
   sync.enable(ctx,uri);
   var first=cr.output.toString();
   assert first.contains("UTC · setup") && first.contains("Previous file write unknown"):first;
   assert first.contains("task_missing") && first.contains("resume_bound") && first.contains("System on") && first.contains("Daemon setting off") && !first.contains("SECRET"):first;
   assert sync.status(ctx).startsWith("Auto export on") && cr.writes==1;
   refused(Uri.parse("content://private/document/OTHER"));
   assert cr.grants.size()==1;
   System.out.println("PASS initial report, private URI omitted, single destination and persistent 15 min job");
   SpaceSessions.INSTANCE.events="verified";
   sync.update(ctx,()->true);
   assert cr.writes==1;
   cr.offline=true;sync.update(ctx,()->false);
   assert sync.status(ctx).equals("Last export failed") && cr.writes==1;
   cr.offline=false;sync.update(ctx,()->false);
   assert cr.writes==2 && cr.output.toString().contains("verified") && !cr.output.toString().contains("task_missing");
   assert sync.status(ctx).startsWith("Auto export on");
   assert cr.output.toString().contains("UTC · scheduled");
   assert !cr.output.toString().contains("Previous file write unknown");
   System.out.println("PASS cancelled tick, provider error then successful overwrite");
   SpaceSessions.INSTANCE.events="x".repeat(17000);
   assert !sync.updateNow(ctx) && cr.writes==2;
   SpaceSessions.INSTANCE.events="page_check";
   assert sync.updateNow(ctx) && cr.output.toString().contains("UTC · manual");
   assert cr.output.toString().contains("page_check") && !cr.output.toString().contains("SECRET");
   assert sync.report(ctx).contains("UTC · preview") && cr.writes==3;
   System.out.println("PASS manual update, generated time, previous write marker and size bound");
   sync.disable(ctx);sync.update(ctx,()->false);
   assert cr.grants.isEmpty() && !sync.enabled(ctx) && cr.writes==3 && ctx.scheduler.pending==null;
   System.out.println("PASS stop releases write grant, cancels job and prevents stale tick");
   sync.enable(ctx,uri);cr.grants.clear();sync.update(ctx,()->false);
   assert !sync.updateNow(ctx);
   assert cr.writes==4 && sync.status(ctx).equals("Auto export needs setup");
   sync.disable(ctx);
   System.out.println("PASS revoked access prevents writes");
   ctx.scheduler.reject=true;refused(uri);
   assert cr.grants.isEmpty() && !sync.enabled(ctx) && ctx.scheduler.pending==null;
   System.out.println("PASS scheduler refusal rolls back local destination and grant");
 }
}"""
}
with tempfile.TemporaryDirectory() as tmp:
    paths=[]
    for name,body in fixtures.items():
        pkg,_,base=name.rpartition(".")
        file=Path(tmp)/(base+".java")
        file.write_text(f"package {pkg}; import android.content.*; import android.net.Uri; import android.app.job.*; import java.util.*; import java.io.*; import {host}*;\n"+body+"\n")
        paths.append(str(file))
    cp=os.pathsep.join([tmp,str(classes),str(stdlib)])
    subprocess.run(["javac","-proc:none","-cp",cp,"-d",tmp,*paths],check=True,cwd=tmp)
    subprocess.run(["java","-ea","-cp",cp,host+"TestSync"],check=True,cwd=tmp)
