"""JDK 21. Real notification service, route, history, and release keeper with local Android doubles."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess

root=Path(__file__).resolve().parents[1]
base=root/'Bcore/src/main/java/top/niunaijun/blackbox'
core=base/'core/system'
n=core/'notification'
pkg='top.niunaijun.blackbox.core.system'
aidl=next((root/'Bcore/src/main/aidl').rglob('IBNotificationManagerService.aidl')).read_text()
methods=aidl[aidl.index('{')+1:aidl.rindex('}')].replace('in Notification','Notification').replace(';',' throws android.os.RemoteException;')
m=(core/'BProcessManagerService.java').read_text()
assert m.count('onNotificationProcessExit(record);')==1
death=m[m.index('    private void onNotificationProcessExit'):m.index('    public void onProcessDie')]
assert 'cancelAllNotifications' in (base/'fake/service/INotificationManagerProxy.java').read_text()
stubs={
'android.annotation.SuppressLint':'@interface SuppressLint {String value();}',
'android.annotation.TargetApi':'@interface TargetApi {int value();}',
'android.os.Build':'class Build {public static class VERSION {public static int SDK_INT=37;} public static class VERSION_CODES{public static final int O=26,M=23;}}',
'android.os.RemoteException':'class RemoteException extends Exception {}',
'android.os.SystemClock':'class SystemClock {public static long now; public static long elapsedRealtime(){return now;}}',
'android.os.IBinder':'interface IBinder {interface DeathRecipient {void binderDied();} void linkToDeath(DeathRecipient r,int flags) throws RemoteException; boolean unlinkToDeath(DeathRecipient r,int flags); boolean isBinderAlive();}',
'android.os.Binder':'class Binder implements IBinder {public static int getCallingPid(){return 9;}public boolean live=true;public DeathRecipient watch;public void linkToDeath(DeathRecipient r,int flags) throws RemoteException {if (!live)throw new RemoteException();assert watch==null;watch=r;} public boolean unlinkToDeath(DeathRecipient r,int flags){if (watch!=r)return false;watch=null;return true;} public boolean isBinderAlive(){return live;}}',
'android.R':'class R {public static class drawable{public static int ic_dialog_info=1;}}',
'android.util.AtomicFile':'''class AtomicFile {
 java.io.File f;public AtomicFile(java.io.File f){this.f=f;}
 public java.io.FileOutputStream startWrite() throws Exception {return new java.io.FileOutputStream(f+".tmp");}
 public void finishWrite(java.io.FileOutputStream out)throws Exception{out.close();assert new java.io.File(f+".tmp").renameTo(f);}
 public void failWrite(java.io.FileOutputStream out){throw new AssertionError();}
}''',
'android.util.Pair':'''class Pair<A,B> {
 public final A first;public final B second;
 Pair(A a,B b){first=a;second=b;}
 public static <A,B> Pair<A,B> create(A a,B b){return new Pair<>(a,b);}
 public boolean equals(Object o){return o instanceof Pair p && java.util.Objects.equals(p.first,first)&&java.util.Objects.equals(p.second,second);}
 public int hashCode(){return java.util.Objects.hash(first,second);}
}''',
'android.graphics.drawable.Icon':'''class Icon {public static int TYPE_RESOURCE=1;public static Icon createWithResource(String s,int i){return new Icon();}
 public int getType(){return 1;}public String getResPackage(){return "host";}}''',
'android.app.Notification':'''class Notification {
 public android.graphics.drawable.Icon mSmallIcon;
 public String id="messages", group;
 public int icon;
 public String getChannelId(){return id;}
 public android.graphics.drawable.Icon getSmallIcon(){return mSmallIcon;}
}''',
'android.app.NotificationChannel':'''class NotificationChannel {
 public String id, group; public int imp;
 public NotificationChannel(String s,CharSequence t,int i){id=s;imp=i;}
 public String getId(){return id;}public String getName(){return id;}public int getImportance(){return imp;}
 public void setGroup(String g){group=g;}public String getGroup(){return group;}
 public void setDescription(String d){} public String getDescription(){return "";}
 public void setShowBadge(boolean b){}public boolean canShowBadge(){return true;}
}''',
'android.app.NotificationChannelGroup':'''class NotificationChannelGroup {
 public String id;public boolean blocked;
 public NotificationChannelGroup(String id,CharSequence name){this.id=id;}
 public String getId(){return id;}public boolean isBlocked(){return blocked;}
}''',
'android.service.notification.StatusBarNotification':'record StatusBarNotification(String getTag,int getId){}',
'android.app.NotificationManager':'''class NotificationManager {
 public static int IMPORTANCE_NONE=0, IMPORTANCE_HIGH=4;
 public boolean enabled=true, bad, noSnapshot;
 public final java.util.Map<String,NotificationChannel> channels=new java.util.LinkedHashMap<>();
 public final java.util.Map<String,NotificationChannelGroup> groups=new java.util.HashMap<>();
 public final java.util.Map<android.service.notification.StatusBarNotification,Notification> rows=new java.util.HashMap<>();
 public boolean areNotificationsEnabled(){return enabled;}
 public void notify(String tag,int id,Notification n){if(bad)throw new IllegalStateException("secret");rows.put(new android.service.notification.StatusBarNotification(tag,id),n);}
 public void cancel(String tag,int id){rows.remove(new android.service.notification.StatusBarNotification(tag,id));}
 public android.service.notification.StatusBarNotification[] getActiveNotifications(){
  if(noSnapshot)throw new IllegalStateException();
  return rows.keySet().toArray(android.service.notification.StatusBarNotification[]::new);}
 public void createNotificationChannel(NotificationChannel c){
  if(c.group!=null&&!groups.containsKey(c.group))throw new IllegalArgumentException();
  var stored=new NotificationChannel(c.id,c.id,c.imp);
  stored.group=c.group;
  channels.putIfAbsent(c.id,stored);
 }
 public NotificationChannel getNotificationChannel(String s){NotificationChannel c=channels.get(s);if(c==null)return null;NotificationChannel copy=new NotificationChannel(c.id,c.id,c.imp);copy.group=c.group;return copy;}
 public java.util.List<NotificationChannel> getNotificationChannels(){return channels.keySet().stream().map(this::getNotificationChannel).toList();}
 public void deleteNotificationChannel(String s){channels.remove(s);}
 public NotificationChannelGroup getNotificationChannelGroup(String id){return groups.get(id);}
 public void createNotificationChannelGroup(NotificationChannelGroup g){groups.putIfAbsent(g.id,g);}
 public void deleteNotificationChannelGroup(String s){groups.remove(s);channels.values().removeIf(c->s.equals(c.group));}
}''',
'android.content.Context':'''class Context {
 public static final int BIND_AUTO_CREATE=1;public static final String NOTIFICATION_SERVICE="notification";
 public int icon=1;public Context getApplicationInfo(){return this;}
 public android.app.NotificationManager manager=new android.app.NotificationManager();
 public Object getSystemService(String name){return manager;}
 public java.io.File getNoBackupFilesDir(){return new java.io.File(".");}
}''',
'android.content.ComponentName':'record ComponentName(String getPackageName,String getClassName){}',
'android.content.Intent':'''class Intent {public Intent(String s){}public ComponentName cmp;
 public void setComponent(ComponentName n){cmp=n;} public void setIdentifier(String s){}
 public void putExtra(String k,int i){}}''',
'android.content.ServiceConnection':'''interface ServiceConnection {void onServiceConnected(ComponentName c,android.os.IBinder b);
 void onServiceDisconnected(ComponentName c);void onBindingDied(ComponentName c);void onNullBinding(ComponentName c);}''',
'android.app.Service':'''class Service extends android.content.Context {
 int count,mode; android.content.ServiceConnection last;android.content.ComponentName cmp;
 public boolean bindService(android.content.Intent i,android.content.ServiceConnection conn,int flags){
  last=conn;cmp=i.cmp;count++;if(mode==1)return false;
  if(mode==2)throw new SecurityException();
  if(mode==0)conn.onServiceConnected(cmp,new android.os.Binder());return true;}
 public void unbindService(android.content.ServiceConnection c){}
 public int count(){return count;} public void mode(int m){mode=m;}
 public android.content.ServiceConnection last(){return last;}
}''',
'top.niunaijun.blackbox.BlackBoxCore':'''class BlackBoxCore {
 public static BlackBoxCore get(){return new BlackBoxCore();}
 public static android.os.IBinder binder;
 public android.os.IBinder getService(String name){return binder;}
 static android.content.Context app=new android.content.Context();public static android.content.Context getContext(){return app;}
 public static String getHostPkg(){return "host";}}''',
'top.niunaijun.blackbox.utils.compat.BuildCompat':'class BuildCompat {public static boolean isOreo(){return true;}}',
'top.niunaijun.blackbox.proxy.ProxyManifest':'class ProxyManifest {public static String getProxyService(int slot){return "p"+slot;}}',
'top.niunaijun.blackbox.proxy.ProxyService':'class ProxyService {public static String ACTION_KEEP_ALIVE="keep";}',
'android.util.Log':'class Log {public static int w(String s,String m){return 0;}}',
'top.niunaijun.blackbox.app.BActivityThread':'class BActivityThread {public static int getUserId(){return 1;}}',
pkg+'.ServiceManager':'class ServiceManager {public static String NOTIFICATION_MANAGER="notification";}',
'top.niunaijun.blackbox.fake.frameworks.BlackManager':'''abstract class BlackManager<S> {
 protected abstract String getServiceName();
 public S getService(){return null;}
}''',
pkg+'.notification.IBNotificationManagerService': 'interface IBNotificationManagerService {android.os.IBinder asBinder();'+methods+' abstract class Stub extends android.os.Binder implements IBNotificationManagerService{public android.os.IBinder asBinder(){return this;} public static IBNotificationManagerService asInterface(android.os.IBinder b){return (IBNotificationManagerService)b;}}}',
pkg+'.notification.NotificationChannelManager':'class NotificationChannelManager {public static NotificationChannelManager get(){return null;}}',
pkg+'.ISystemService':'interface ISystemService {void systemReady();}',
pkg+'.user.BUserInfo':'class BUserInfo {public int id;public BUserInfo(int i){id=i;}}',
pkg+'.user.BUserManagerService':'''class BUserManagerService {
 public static final java.util.List<BUserInfo> users=new java.util.ArrayList<>();
 public static BUserManagerService get(){return new BUserManagerService();}
 public java.util.List<BUserInfo> getUsers(){return users;}
 public BUserInfo getUserInfo(int id){for(var u:users)if(u.id==id)return u;return null;}}''',
pkg+'.pm.BPackageManagerService':'''class BPackageManagerService {
 public static boolean available=true;public static BPackageManagerService get(){return new BPackageManagerService();}
 public boolean isInstalled(String p,int u){return available;}}''',
pkg+'.ProcessRecord':'''class ProcessRecord {
 public int userId,bpid,diagnosticNumber=1;public static boolean bad;
 public ProcessRecord(int u){userId=u;bpid=u;}
 public String getPackageName(){return "com.facebook.aura";}
 public ProcessRecord bActivityThread=this;private final android.os.Binder token=new android.os.Binder(); public android.os.Binder asBinder(){return token;}
 public void bindApplication(){if(bad)throw new IllegalStateException();}
}''',
pkg+'.PushReceiver':'class PushReceiver { static int samples; static void sample(ProcessRecord p){samples++;} static void inspect(ProcessRecord p){} }',
pkg+'.MuseProcesses':'''class MuseProcesses {static String PKG="com.facebook.aura";
 static boolean isMain(ProcessRecord p,int u){return p.userId==u;}}''',
pkg+'.BProcessManagerService':'''class BProcessManagerService {
 public static ProcessRecord p=new ProcessRecord(1);public static boolean unavailable;
 public static BProcessManagerService get(){return new BProcessManagerService();}
 public ProcessRecord findProcessByPid(int pid){return p;}
 public ProcessRecord startProcessLocked(String pkg,String name,int id,int slot,int pid){return unavailable?null:(p=new ProcessRecord(id));}
 public ProcessRecord findProcessRecord(String a,String b,int u){return p;}
 public void exit(){onNotificationProcessExit(p);}
'''+death+'}',
}
for name in ('Notification','NotificationChannel','NotificationChannelGroup'):
 ctx=name+('O' if name=='Notification' else '')+'Context'
 stubs['black.android.app.'+ctx]='class '+ctx+' { public '+name+''' n;
 public String mId(){return n.id;} public void _set_mId(String s){n.id=s;}
 public Object _check_mChannelId(){return this;}public void _set_mChannelId(String s){n.id=s;}
 public Object _check_mGroupKey(){return null;} public String mGroupKey(){return null;} public void _set_mGroupKey(String g){}
 public List<NotificationChannel> mChannels(){return null;} }'''
 key='BR'+ctx[:-7]
 stubs['black.android.app.'+key]='class '+key+' {public static '+ctx+' get('+name+' n){var c=new '+ctx+'();c.n=n;return c;}}'
imports='import java.util.*;import android.app.*;import top.niunaijun.blackbox.core.system.notification.*;'
with TemporaryDirectory() as folder:
 t=Path(folder)
 for name,body in stubs.items():
  namespace,cls=name.rsplit('.',1)
  (t/(cls+'.java')).write_text('package '+namespace+';\n'+imports+'\npublic '+body)
 (t/'PresenceFixture.java').write_text('package top.niunaijun.blackbox.core.system.notification; public class PresenceFixture {public static String key(String tag){return NotificationRoute.tag("com.facebook.aura",1,tag);} public static BNotificationManagerService make(java.util.concurrent.ScheduledExecutorService timer){return new BNotificationManagerService(new NotificationPresence(timer));}}')
 files=[n/(c+'.java') for c in ['BNotificationManagerService','NotificationPresence','NotificationRoute','NotificationRecord','NotificationChecks']]
 subprocess.run(['javac','-d',t,core/'NotificationKeeper.java',base/'GuestWatch.java',*files,base/'fake/frameworks/BNotificationManager.java',root/'tests/NotificationTests.java',*t.glob('*.java')],check=True)
 subprocess.run(['java','-ea','-cp',t,pkg+'.NotificationTests'],cwd=t,check=True,timeout=20)
