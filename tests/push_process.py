"""JDK 21. Run production process death, prepare and dispatch code against synthetic profiles."""
from pathlib import Path
import tempfile,subprocess
core=Path(__file__).resolve().parents[1]/'Bcore/src/main/java/top/niunaijun/blackbox/core/system'
def body(f,sig):
    s=(core/(f+'.java')).read_text()
    i=s.index('    '+sig)
    return s[i:s.index('\n    }',i)+6]
def pm(sig):return body('BProcessManagerService',sig).replace('NotificationChecks.Event.gms_ended','Event.gms_ended')
def am(sig):return body('am/BActivityManagerService',sig)
push=(core/'PushReceiver.java').read_text().split('public final class PushReceiver',1)[1]
events=(core/'notification/NotificationChecks.java').read_text().split('public enum Event {')[1].split('}')[0]
permission=(core.parent.parent/'fake/service/IPermissionManagerProxy.java').read_text()
query=permission[permission.index('    static boolean providerQuery('):permission.index('    @Override',permission.index('    static boolean providerQuery('))]
branch=permission[permission.index('            if ("checkPermission".equals(methodName)'):permission.index('            int virtualUid =')]
code="""import java.util.*;
public class Replay {
 enum Event {"""+events+"""}
 static List<Event> events=new ArrayList<>();
 static class NotificationChecks {
  static void client(Client marker){marks.add(marker);}
  static void record(Event e,int u){events.add(e);}
  static void process(Event e,int u,int n){record(e,u);}
 }
 enum Client {registration_permission_ok,registration_permission_denied,registration_provider_unverified}
 static List<Client> marks=new ArrayList<>();
 static class Platform {
  int calls;int result;Object[] asked;
  Object invoke(Object proxy,Object method,Object[] args){calls++;asked=args;return result;}
 }
 static class Permissions extends Platform {
"""+query+"""
  Object check(Object[] args){
   Object method=null,proxy=null;
   String methodName="checkPermission",virtualPkg=pkg;
   int virtualUserId=7,hostUserId=0;
"""+branch+"""
   return -2;
  }
 }
 static class RemoteException extends Exception {}
 static class Component {String getPackageName(){return pkg;}}
 static String pkg="com.facebook.aura",gms="com.google.android.gms",tag=pkg+":push";
 static class Intent {
  String action="com.google.android.c2dm.intent.RECEIVE",dest=pkg;Intent selector;
  Intent(){} Intent(String a){action=a;} String getAction(){return action;} void setAction(String a){action=a;}
  Intent setPackage(String p){dest=p;return this;}String getPackage(){return dest;}
  Component getComponent(){return null;} void setComponent(Object c){} Intent getSelector(){return selector;}
 }
 static class PackageInfo {String[] signatures={"trusted"};}
 static PackageInfo guest=new PackageInfo();
 static class PackageManager {
  static int PERMISSION_GRANTED=0, PERMISSION_DENIED=-1;static int GET_SIGNATURES=1;static class NameNotFoundException extends Exception{}
  PackageInfo getPackageInfo(String pkg,int f){return new PackageInfo();}
 }
 static class BlackBoxCore {
  static BlackBoxCore getBPackageManager(){return new BlackBoxCore();}
  BlackBoxCore getServiceWithFallback(){return this;}
  boolean matchesPushProvider(int user){return PushReceiver.providerForCaller(user);}
 static String getHostPkg(){return "host";}static PackageManager getPackageManager(){return new PackageManager();}}
 static int GET_META_DATA=1;
 static String TAG="test";
 static class Slog {static void d(String tag,String message){}}
 static class Log {static void i(String tag,String message){}}
 static class ExitDiagnostics {static void ended(ProcessRecord p){}}
 static class SpaceTrace {static boolean shortcuts(){return true;}}
 static class ActivityInfo {String packageName=pkg,processName=tag,permission="com.google.android.c2dm.permission.SEND";boolean enabled=true,exported=true;}
 static class ResolveInfo {ActivityInfo activityInfo=new ActivityInfo();}
 static ResolveInfo target=new ResolveInfo();
 static List<ResolveInfo> rows=List.of(target);
 static class BUserHandle {static int getUid(int user,int app){return user*100000+app;}}
 static class BPackageManagerService {
  static BPackageManagerService get(){return new BPackageManagerService();}
  int getAppId(String name){return pkg.equals(name)?42:43;}
  boolean isInstalled(String name,int u){return installed;}
  // The guest-facing compatibility result mirrors the host even when the raw signer differs.
  PackageInfo getPackageInfo(String name,int flags,int u){return new PackageInfo();}
  static class BPackageSettings {
   static class Apk {String[] mSignatures=guest.signatures;}
   Apk pkg=new Apk();boolean getInstalled(int u){return installed&&u==7;}
  }
  static class sUserManager {static boolean exists(int u){return u==7;}}
  final Map<String,BPackageSettings> mPackages=Map.of(gms,new BPackageSettings());
"""+body('pm/BPackageManagerService','public boolean hasInstalledSigner(').replace("android.content.pm.Signature","String")+"""
  List<ResolveInfo> queryBroadcastReceivers(Intent i,int flags,String type,int user){return rows;}
 }
 static class PendingResultData {PendingResultData build(){return this;}void finish(){}}
 static class ReceiverData {Intent intent; ActivityInfo activityInfo; PendingResultData data;}
 static class Binder {static int caller=100;static int getCallingPid(){return caller;}}
 static class ProcessRecord {
  String processName,owner;
  int userId,buid,pid,bpid,bound,delivered,diagnosticNumber=6;
  boolean alive=true;
  ProcessRecord(String p,int u,int id){userId=u;pid=bpid=id;processName=p;owner=p.startsWith(pkg)?pkg:gms;buid=owner.equals(pkg)?42:43;}
  String getPackageName(){return owner;}
  ProcessRecord bActivityThread=this;ProcessRecord asBinder(){return this;}
  boolean isBinderAlive(){return alive;}
  void bindApplication()throws RemoteException{bound++;}
  void scheduleReceiver(ReceiverData data)throws RemoteException{if(!alive)throw new RemoteException();delivered++;}
 }
 static ProcessRecord main=new ProcessRecord(pkg,7,10),sender=new ProcessRecord(gms,7,100);
 static boolean held=true,installed=true;
 static class DaemonService {static boolean holds(ProcessRecord p){return held && p==main;}}
 static class MuseProcesses {
  static String PKG=pkg;
"""+body('MuseProcesses','static boolean removeExact(')+body('MuseProcesses','static boolean isMain(')+"""
 }
 static class PushReceiver"""+push+"""
 static class BProcessManagerService {
  static BProcessManagerService manager=new BProcessManagerService();
  static BProcessManagerService get(){return manager;}
  final Map<Integer,Map<String,ProcessRecord>> mProcessMap=new HashMap<>();
  final List<ProcessRecord> mPidsSelfLocked=new ArrayList<>();
  final Object mProcessLock=new Object();
  List<ProcessRecord> getPackageProcessAsUser(String p,int user){return new ArrayList<>(mPidsSelfLocked);}
  int starts,removed,dead;
  void add(ProcessRecord p){mPidsSelfLocked.add(p);mProcessMap.computeIfAbsent(p.userId*100000+p.buid,k->new HashMap<>()).put(p.processName,p);}
  void removeProc(ProcessRecord p){removed++;}
  void onNotificationProcessExit(ProcessRecord p){dead++;}
  boolean ownsMuse(ProcessRecord p,int u){return p==main&&p.alive&&findProcessRecord(pkg,pkg,u)==p;}
  ProcessRecord startProcessLocked(String pkg,String name,int u,int slot,int caller){
   starts++;ProcessRecord p=new ProcessRecord(name,u,12);add(p);return p;
  }
"""+pm('public void onProcessDie(')+pm('public ProcessRecord findProcessByPid(')+pm('public ProcessRecord findProcessRecord(')+pm('boolean prepareTokenProcess(')+pm('boolean preparePushProcess(')+"""
 }
 static class BroadcastManager {void sendBroadcast(PendingResultData d){}}
 BroadcastManager mBroadcastManager=new BroadcastManager();
"""+am('public Intent sendBroadcast(')+am('public void scheduleBroadcastReceiver(')+"""
 public static void main(String[] args)throws Exception{
  Replay r=new Replay();var pm=BProcessManagerService.get();
  var zero=new ProcessRecord(tag,0,70);var old=new ProcessRecord(tag,7,12);var replacement=new ProcessRecord(tag,7,12);
  pm.add(zero);pm.add(old);pm.add(replacement);pm.add(main);pm.add(sender);
  pm.onProcessDie(old);pm.onProcessDie(old);
  assert pm.dead==0 && pm.removed==0 && pm.findProcessRecord(pkg,tag,7)==replacement;
  pm.onProcessDie(replacement);pm.onProcessDie(replacement);
  assert pm.dead==1 && pm.removed==1 && pm.findProcessRecord(pkg,tag,7)==null;
  assert pm.findProcessRecord(pkg,tag,0)==zero && pm.findProcessRecord(pkg,pkg,7)==main;
  System.out.println("PASS stale death, duplicate death, slot reuse and profile zero isolation");
  Intent in=new Intent();var a=target.activityInfo;
  PushReceiver.inspect(main);assert events.contains(Event.route_aux) && events.contains(Event.gms_installed);
  assert events.contains(Event.gms_live);
  sender.alive=false;PushReceiver.inspect(main);sender.alive=true;
  assert events.contains(Event.gms_not_running);
  events.clear(); PushReceiver.sample(main);assert events.equals(List.of(Event.gms_sample_live));
  events.clear(); sender.userId=0; PushReceiver.sample(main);sender.userId=7;
  assert events.equals(List.of(Event.gms_sample_idle));
  events.clear();held=false;PushReceiver.sample(main);held=true;assert events.isEmpty();
  System.out.println("PASS delayed Play services sample respects profile and binding");
  held=false;r.sendBroadcast(in,null,7);held=true;
  installed=false;r.sendBroadcast(in,null,7);installed=true;
  sender.userId=0;r.sendBroadcast(in,null,7);sender.userId=7;
  sender.alive=false;r.sendBroadcast(in,null,7);sender.alive=true;
  main.alive=false;r.sendBroadcast(in,null,7);main.alive=true;
  guest.signatures[0]="other";r.sendBroadcast(in,null,7);guest.signatures[0]="trusted";
  a.permission=null;r.sendBroadcast(in,null,7);a.permission="com.google.android.c2dm.permission.SEND";
  a.exported=false;r.sendBroadcast(in,null,7);a.exported=true;
  a.enabled=false;r.sendBroadcast(in,null,7);a.enabled=true;
  in.selector=new Intent();r.sendBroadcast(in,null,7);in.selector=null;
  in.dest="other";r.sendBroadcast(in,null,7);in.dest=pkg;
  rows=List.of(target,target);r.sendBroadcast(in,null,7);rows=List.of(target);
  in.action="other";r.sendBroadcast(in,null,7);in.action=new Intent().action;
  r.scheduleBroadcastReceiver(in,new PendingResultData(),7);
  assert pm.starts==0 && events.contains(Event.push_aux_missing) && zero.delivered==0;
  System.out.println("PASS no wake without original authorized provider, binding or unique protected target");
  r.sendBroadcast(in,null,7);
  var live=pm.findProcessRecord(pkg,tag,7);
  assert live!=null && pm.starts==1 && live.bound==1 && live.delivered==0;
  r.scheduleBroadcastReceiver(in,new PendingResultData(),7);
  assert live.delivered==1 && zero.delivered==0 && main.delivered==0 && events.contains(Event.push_queued);
  r.sendBroadcast(in,null,7);pm.onProcessDie(live);r.scheduleBroadcastReceiver(in,new PendingResultData(),7);
  assert pm.starts==1 && live.delivered==1 && zero.delivered==0;
  System.out.println("PASS missing auxiliary prepared once, standard dispatch only, no replay after late loss");
  a.processName=pkg;r.sendBroadcast(in,null,7);r.scheduleBroadcastReceiver(in,new PendingResultData(),7);
  assert main.delivered==1 && pm.starts==1;
  System.out.println("PASS live main receiver delivered once without secondary process");
  Intent token=new Intent("com.google.iid.TOKEN_REQUEST").setPackage(gms);
  a.packageName=gms;a.processName=gms+".persistent";a.permission=null;
  events.clear();PushReceiver.inspect(main);
  assert events.contains(Event.token_route_ready) && pm.starts==1;
  r.sendBroadcast(token,null,7);
  assert !PushReceiver.providerForCaller(7);
  Binder.caller=main.pid;
  assert PushReceiver.providerForCaller(7) && !PushReceiver.providerForCaller(0);
  var check=new Permissions();String send="com.google.android.c2dm.permission.SEND";
  Object[] args37={gms,send,"testDevice",7};
  check.result=-1;
  assert check.check(args37).equals(-1) && check.calls==1 && marks.contains(Client.registration_permission_denied);
  assert Arrays.equals(check.asked,new Object[]{gms,send,"testDevice",0}) && args37[3].equals(7);
  check.result=0;
  assert check.check(new Object[]{gms,send,0}).equals(0) && check.calls==2 && marks.contains(Client.registration_permission_ok);
  assert check.check(new Object[]{pkg,send,7}).equals(-2) && check.check(new Object[]{gms,"other",7}).equals(-2);
  assert check.check(new Object[]{gms,send,8}).equals(-2) && check.calls==2;
  guest.signatures[0]="other";
  assert check.check(args37).equals(-1) && marks.contains(Client.registration_provider_unverified) && check.calls==2;
  guest.signatures[0]="trusted";
  System.out.println("PASS provider identity, Android denial preserved, user and device arguments, stale signer");
  rows=List.of();r.sendBroadcast(token,null,7);PushReceiver.inspect(main);
  assert events.contains(Event.token_no_match) && events.contains(Event.token_route_none);
  rows=List.of(target,target);r.sendBroadcast(token,null,7);rows=List.of(target);
  token.dest="other";r.sendBroadcast(token,null,7);token.dest=gms;
  token.selector=in;r.sendBroadcast(token,null,7);token.selector=null;
  a.permission="protected";r.sendBroadcast(token,null,7);a.permission=null;
  a.exported=false;r.sendBroadcast(token,null,7);a.exported=true;
  a.enabled=false;r.sendBroadcast(token,null,7);a.enabled=true;
  String name=a.processName;a.processName="other";r.sendBroadcast(token,null,7);a.processName=name;
  held=false;r.sendBroadcast(token,null,7);held=true;
  installed=false;r.sendBroadcast(token,null,7);installed=true;
  guest.signatures[0]="other";assert !PushReceiver.providerForCaller(7);
  r.sendBroadcast(token,null,7);guest.signatures[0]="trusted";
  r.sendBroadcast(token,null,0);
  r.scheduleBroadcastReceiver(token,new PendingResultData(),7);
  assert pm.starts==1 && events.contains(Event.token_missing) && events.contains(Event.token_ineligible);
  System.out.println("PASS no token wake from topology, wrong caller, user, signer, target, permission or late dispatch");
  r.sendBroadcast(token,null,7);
  var provider=pm.findProcessRecord(gms,name,7);
  assert pm.starts==2 && provider.bound==1 && provider.delivered==0 && events.contains(Event.token_prepared);
  r.scheduleBroadcastReceiver(token,new PendingResultData(),7);
  r.sendBroadcast(token,null,7);
  assert provider.delivered==1 && events.contains(Event.token_queued) && events.contains(Event.token_running);
  pm.onProcessDie(provider);r.scheduleBroadcastReceiver(token,new PendingResultData(),7);
  assert pm.starts==2 && provider.delivered==1 && main.delivered==1 && zero.delivered==0;
  System.out.println("PASS one cold provider, ordinary token dispatch, reuse and no late replay");
 }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    (Path(tmp)/'Replay.java').write_text(code)
    subprocess.run(['javac','Replay.java'],cwd=tmp,check=True)
    subprocess.run(['java','-ea','Replay'],cwd=tmp,check=True)
