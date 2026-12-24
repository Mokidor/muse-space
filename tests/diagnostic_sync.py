"""Run the actual release DiagnosticSync bytecode with a simulated document provider and scheduler."""
from pathlib import Path
import tempfile, subprocess, os
root = Path(__file__).resolve().parents[1]
classes = root / "app/build/tmp/kotlin-classes/release"
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))
stdlib = sorted((cache/"caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib").glob("*/*/kotlin-stdlib-[0-9]*.jar"))[-1]
host = "top.niunaijun.blackboxa.view.main."
fixtures = {
"android.os.Bundle":"public class Bundle {}",
"android.os.CancellationSignal":"public class CancellationSignal {}",
"android.net.Uri": """public record Uri(String value) {
 public static Uri parse(String value){return new Uri(value);}
 public String getAuthority(){return java.net.URI.create(value).getAuthority();}
 public String getScheme(){return value.split(":")[0];}
 public String toString(){return value;}
}""",
"android.provider.DocumentsContract": """public class DocumentsContract {
 public static boolean isDocumentUri(Context c, Uri uri){return uri.value().contains("/document/");}
}""",
"android.content.UriPermission": """public record UriPermission(Uri uri){
 public Uri getUri(){return uri;}
 public static boolean read;
 public boolean isReadPermission(){return read;}
 public boolean isWritePermission(){return true;}
}""",
"android.content.ComponentName": "public record ComponentName(Context ctx, Class<?> type){}",
"android.content.ContentResolver": """public class ContentResolver {
 public List<UriPermission> grants=new ArrayList<>();
 public int writes, opens, reads, refreshes;
 public boolean rejectWt;
 public boolean refresh(Uri uri,android.os.Bundle a,android.os.CancellationSignal b){refreshes++;return false;}
 public boolean noRead, stale, trailing, readFailure, fallback;
 public String lastMode;
 public int slow;
 public InputStream openInputStream(Uri uri) throws IOException {
   assert UriPermission.read && grants.contains(new UriPermission(uri));reads++;
   if(readFailure)throw new IOException("SECRET");
   if(stale || slow-->0)return new ByteArrayInputStream("OLD".getBytes());
   byte[] data=output.toByteArray();
   return new ByteArrayInputStream(trailing?Arrays.copyOf(data,data.length+3):data);
 }
 public boolean missing, denied, shortWrite, failOnce, unsupported;

 public boolean offline, refuse;
 public ByteArrayOutputStream output;
 public List<UriPermission> getPersistedUriPermissions(){return grants;}
 public void takePersistableUriPermission(Uri uri,int mode){
   if(mode==1){if(noRead)throw new SecurityException();UriPermission.read=true;return;}
   assert mode==2;
   if(!refuse && grants.isEmpty())grants.add(new UriPermission(uri));
 }
 public void releasePersistableUriPermission(Uri uri,int mode){
   assert mode==2||mode==3;
   if(mode==3)UriPermission.read=false;
   grants.remove(new UriPermission(uri));
 }
 public OutputStream openOutputStream(Uri uri,String mode) throws IOException {
   assert grants.contains(new UriPermission(uri)) && (mode.equals("wt")||mode.equals("rwt"));
   lastMode=mode;
   if(rejectWt && mode.equals("wt"))throw new UnsupportedOperationException();
   if(fallback && mode.equals("rwt"))throw new IllegalArgumentException();
   opens++;
   if(denied)throw new SecurityException("SECRET");
   if(missing)throw new FileNotFoundException("SECRET");
   if(unsupported)throw new UnsupportedOperationException("SECRET");
   if(failOnce){failOnce=false;return null;}
   if(offline)throw new IOException("SECRET");
   if(shortWrite)return new OutputStream(){
     public void write(int b)throws IOException{throw new IOException("SECRET");}
   };
   writes++;
   return output=new ByteArrayOutputStream();
 }
}""",
"android.content.Context": """public class Context {
 public ContentResolver resolver=new ContentResolver();
 public JobScheduler scheduler=new JobScheduler();
 public ContentResolver getContentResolver(){return resolver;}
 public File getNoBackupFilesDir(){return new File(".");}
 public boolean unavailable;
 public <T>T getSystemService(Class<T> type){
   if(type==JobScheduler.class)return type.cast(scheduler);
   if(unavailable)throw new SecurityException("SECRET");
   if(type==android.app.ActivityManager.class)return type.cast(new android.app.ActivityManager());
   if(type==android.os.PowerManager.class)return type.cast(new android.os.PowerManager());
   if(type==android.net.ConnectivityManager.class)return type.cast(new android.net.ConnectivityManager());
   return null;
 }
}""",
"android.app.ActivityManager":"public class ActivityManager {public boolean isBackgroundRestricted(){return true;}}",
"android.os.PowerManager":"public class PowerManager {public boolean isDeviceIdleMode(){return false;} public boolean isPowerSaveMode(){return true;}}",
"android.net.ConnectivityManager":"public class ConnectivityManager {public static int state=3; public int getRestrictBackgroundStatus(){return state;}}",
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
"top.niunaijun.blackbox.ShareLaunch":"""public class ShareLaunch {
 public static String diagnostics(Context c){return "chooser_request";}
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
   assert first.contains("Host at export · background restricted on · idle off · power saver on · data saver restricted"):first;
   ctx.unavailable=true;
   String missing=sync.report(ctx);
   assert missing.contains("background restricted unknown · idle unknown · power saver unknown · data saver unknown")&&!missing.contains("SECRET");
   ctx.unavailable=false;
   android.net.ConnectivityManager.state=2;assert sync.report(ctx).contains("data saver exempt");
   android.net.ConnectivityManager.state=1;assert sync.report(ctx).contains("data saver off");
   System.out.println("PASS host limits at export, exempt and unavailable states, no exception contents");
   assert sync.status(ctx).startsWith("Auto export on") && cr.writes==1;
   refused(Uri.parse("content://private/document/OTHER"));
   assert cr.grants.size()==1;
   System.out.println("PASS initial report, private URI omitted, single destination and persistent 15 min job");
   SpaceSessions.INSTANCE.events="verified";
   sync.update(ctx,()->true);
   assert cr.writes==1;
   assert sync.update(ctx,()->false) && cr.writes==1;
   assert new File("diagnostics-last-write").setLastModified(System.currentTimeMillis()-61000);
   cr.offline=true;sync.update(ctx,()->false);
   assert sync.status(ctx).contains("provider is unavailable") && cr.writes==1;
   cr.offline=false;sync.update(ctx,()->false);
   assert cr.writes==2 && cr.output.toString().contains("verified") && !cr.output.toString().contains("task_missing");
   assert sync.status(ctx).startsWith("Auto export on");
   assert cr.output.toString().contains("UTC · scheduled");
   assert !cr.output.toString().contains("Previous file write unknown");
   System.out.println("PASS cancelled tick, provider error then successful overwrite");
   SpaceSessions.INSTANCE.events="x".repeat(17000);
   assert !sync.updateNow(ctx) && cr.writes==2 && sync.report(ctx).contains("too_large");
   SpaceSessions.INSTANCE.events="page_check";
   assert sync.updateNow(ctx) && cr.output.toString().contains("UTC · manual");
   assert cr.output.toString().contains("chooser_request");
   assert cr.output.toString().contains("page_check") && !cr.output.toString().contains("SECRET");
   assert sync.report(ctx).contains("UTC · preview") && cr.writes==3;
   System.out.println("PASS manual update, generated time, previous write marker and size bound");
   sync.disable(ctx);sync.update(ctx,()->false);
   assert cr.grants.isEmpty() && !sync.enabled(ctx) && cr.writes==3 && ctx.scheduler.pending==null;
   System.out.println("PASS stop releases write grant, cancels job and prevents stale tick");
   sync.enable(ctx,uri);cr.grants.clear();sync.update(ctx,()->false);
   assert !sync.updateNow(ctx);
   assert cr.writes==4 && sync.status(ctx).equals("Auto export needs setup");
   assert sync.manual(ctx)==DiagnosticSync.Issue.permission;
   assert sync.report(ctx).contains("Last export error permission") && !sync.report(ctx).contains("SECRET");
   System.out.println("PASS revoked access prevents writes");
   assert sync.reconnect(ctx,Uri.parse("content://private/document/OTHER"))==DiagnosticSync.Issue.wrong_file;
   assert cr.grants.isEmpty() && cr.writes==4;
   ctx.scheduler.pending=null;
   assert sync.reconnect(ctx,uri)==null && cr.writes==5 && cr.grants.size()==1;
   assert ctx.scheduler.pending!=null && !sync.report(ctx).contains("Last export error");
   System.out.println("PASS only original file reconnects, restoring write access and missing job");
   int n=cr.opens;
   assert sync.confirmation(ctx)==null && cr.lastMode.equals("rwt");
   cr.denied=true;assert sync.manual(ctx)==DiagnosticSync.Issue.permission && cr.opens==n+1;
   cr.denied=false;cr.missing=true;assert sync.manual(ctx)==DiagnosticSync.Issue.missing && cr.opens==n+3;
   cr.missing=false;cr.unsupported=true;assert sync.manual(ctx)==DiagnosticSync.Issue.unsupported && cr.opens==n+5;
   assert !sync.report(ctx).contains("SECRET");
   System.out.println("PASS missing, revoked and unsupported kept distinct without retrying denied access or leaking errors");
   cr.unsupported=false;cr.shortWrite=true;
   assert sync.manual(ctx)==DiagnosticSync.Issue.incomplete && cr.opens==n+6;
   System.out.println("PASS no retry after writing starts");
   cr.shortWrite=false;cr.failOnce=true;
   assert sync.manual(ctx)==null && cr.opens==n+8 && cr.writes==6;
   assert !sync.report(ctx).contains("Last export error") && !cr.output.toString().contains("SECRET");
   System.out.println("PASS transient open failure recovered with exactly one retry");
   sync.disable(ctx);
   assert sync.reconnect(ctx,uri)==DiagnosticSync.Issue.destination && cr.grants.isEmpty();
   int before=cr.writes;
   sync.maintain(ctx);assert cr.writes==before && ctx.scheduler.pending==null;
   sync.enable(ctx,uri);
   ctx.scheduler.pending=null;sync.maintain(ctx);
   assert ctx.scheduler.pending!=null && cr.writes==before+1;
   var job=ctx.scheduler.pending;
   var marker=new File("diagnostics-last-write");
   assert marker.setLastModified(System.currentTimeMillis()-901000);
   sync.maintain(ctx);sync.maintain(ctx);
   assert sync.update(ctx,()->false);
   System.out.println("PASS first scheduled tick coalesced after setup or catch-up, manual write remains available");
   assert cr.writes==before+2 && cr.output.toString().contains("UTC · catch-up") && ctx.scheduler.pending==job;
   assert marker.setLastModified(System.currentTimeMillis()-901000);
   cr.offline=true;int prior=cr.opens;sync.maintain(ctx);sync.maintain(ctx);
   assert cr.opens==prior+2;
   cr.offline=false;assert sync.manual(ctx)==null;
   ctx.scheduler.pending=null;cr.grants.clear();sync.maintain(ctx);
   assert ctx.scheduler.pending==null && cr.writes==before+3 && cr.grants.isEmpty();
   sync.disable(ctx);
   System.out.println("PASS lost job repair, catch-up once, retry throttle, revoked grant and disabled state");
   UriPermission.read=false;
   cr.noRead=true;sync.enable(ctx,uri);int r=cr.reads;
   assert sync.confirmation(ctx)==DiagnosticSync.Issue.unverified && cr.lastMode.equals("wt") && cr.reads==r;
   cr.noRead=false;
   assert sync.reconnect(ctx,uri)==null && sync.confirmation(ctx)==null && cr.reads==r+1;
   System.out.println("PASS upgrade from write-only, same-file consent, verified readback");
   cr.fallback=true;assert sync.manual(ctx)==null && cr.lastMode.equals("wt");cr.fallback=false;
   cr.slow=1;int attempts=cr.writes;
   assert sync.manual(ctx)==null && cr.writes==attempts+1;
   long previous=marker.lastModified();
   cr.stale=true;
   assert sync.manual(ctx)==DiagnosticSync.Issue.stale && cr.writes==attempts+2;
   cr.stale=false;cr.trailing=true;
   assert sync.manual(ctx)==DiagnosticSync.Issue.stale && cr.writes==attempts+3;
   cr.trailing=false;cr.readFailure=true;
   assert sync.manual(ctx)==DiagnosticSync.Issue.unreadable && cr.writes==attempts+4;
   assert marker.lastModified()==previous && !sync.report(ctx).contains("SECRET");
   cr.readFailure=false;assert sync.manual(ctx)==null;
   sync.disable(ctx);assert !UriPermission.read;
   System.out.println("PASS mode fallback, delayed reads, stale file, trailing data, no duplicate overwrite");
   Uri drive=Uri.parse("content://com.google.android.apps.docs.storage/document/SECRET");
   int baseline=cr.writes;
   sync.enable(ctx,drive);
   assert cr.lastMode.equals("wt") && cr.refreshes==1 && cr.writes==baseline+1;
   assert sync.report(ctx).contains("Destination Drive") && !sync.report(ctx).contains("SECRET");
   assert sync.manual(ctx)==null && cr.writes==baseline+2 && cr.refreshes==2;
   cr.rejectWt=true;assert sync.manual(ctx)==null && cr.lastMode.equals("rwt") && cr.writes==baseline+3;
   cr.rejectWt=false;cr.shortWrite=true;
   assert sync.manual(ctx)==DiagnosticSync.Issue.incomplete && cr.refreshes==3;
   cr.shortWrite=false;sync.disable(ctx);
   sync.enable(ctx,Uri.parse("content://com.android.providers.downloads.documents/document/SECRET"));
   assert sync.report(ctx).contains("Destination device") && sync.status(ctx).contains("separate sync");
   assert cr.refreshes==3 && cr.lastMode.equals("rwt");sync.disable(ctx);
   System.out.println("PASS Drive truncating stream, fallback before write, refresh and local-only distinction");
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
