"""Run after assembleRelease. Real app Kotlin bytecode + Java source, synchronous JVM Android doubles."""
from pathlib import Path
from tempfile import TemporaryDirectory
import os, subprocess, shutil

root = Path(__file__).resolve().parents[1]
jars = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))/"caches/modules-2/files-2.1"
sdk = Path(os.environ["ANDROID_HOME"])/"platforms/android-35/android.jar"
app = root/"app/src/main/java/top/niunaijun/blackboxa/view/main"
core = root/"Bcore/src/main/java/top/niunaijun/blackbox"
pkg = "top.niunaijun.blackboxa.view.main"
compiled = root/"app/build/tmp/kotlin-classes/release"
# Optional A/B run with an assembled mt38 checkout and identical test doubles.
current_core,current_compiled = core,compiled
baseline = os.environ.get("PACE_MT36" if os.environ.get("STARTUP_ONLY") else "PACE_MT37" if os.environ.get("FOLD37_ONLY") else "PACE_MT38")
if baseline:
    core = Path(baseline)/"Bcore/src/main/java/top/niunaijun/blackbox"
    compiled = Path(baseline)/"app/build/tmp/kotlin-classes/debug"
    assert ("multitask36" if os.environ.get("STARTUP_ONLY") else "multitask37" if os.environ.get("FOLD37_ONLY") else "multitask38") in (Path(baseline)/"app/build.gradle").read_text()
assert (compiled/pkg.replace(".", "/")/"DualLab.class").is_file(), "assembleRelease first"
def jar(artifact):
    return sorted(jars.glob(f"*/{artifact}/*/*/{artifact}-[0-9]*.jar"))[-1]
stubs = {
"android.os.SystemClock": "class SystemClock {public static long now;public static long currentThreadTimeMillis(){return 0;} public static long uptimeMillis(){return now;} public static long base,originNanos; public static void beginHost(){base=now;originNanos=System.nanoTime();} public static void endHost(){now=elapsedRealtime();originNanos=0;} public static long elapsedRealtime(){return originNanos==0?now:base+(System.nanoTime()-originNanos)/1000000;}}",
"android.app.Service": """class Service extends android.content.Context {
 public static int START_NOT_STICKY=2;
 public void stopSelf(){}
 public static final int START_STICKY=1;
 public void onCreate(){} public void onDestroy(){}
 public android.os.IBinder onBind(android.content.Intent i){return null;}
 public int onStartCommand(android.content.Intent i,int flags,int id){return 1;}
 public void startForeground(int id,Notification n,int... flags){}
 public android.content.pm.ApplicationInfo getApplicationInfo(){return null;}
 public final java.util.List<android.content.ServiceConnection> bound=new java.util.concurrent.CopyOnWriteArrayList<>();
 public boolean rejectUnbind; public volatile int bindMode, binds;
 public boolean bindService(android.content.Intent i,android.content.ServiceConnection c,int flags){
  assert i.action.equals("keep") && i.key!=null; binds++;
  if(bindMode==2)throw new IllegalStateException();
  if(bindMode==1)return false;
  bound.add(c);return true;
 }
 public void unbindService(android.content.ServiceConnection c){
  if(rejectUnbind)throw new IllegalArgumentException(); bound.remove(c);
 }
}""",
"androidx.core.app.NotificationCompat": """class NotificationCompat {
 public static final int PRIORITY_MIN=0;
 public static class Builder {
  public Builder(android.content.Context c,String s){}
  public Builder setContentTitle(String t){return this;} public Builder setContentText(String t){return this;}
  public Builder setSmallIcon(int i){return this;} public Builder setPriority(int i){return this;}
  public Builder setOngoing(boolean b){return this;} public Builder setAutoCancel(boolean b){return this;}
  public android.app.Notification build(){return null;}
 }
}""",
"top.niunaijun.blackbox.core.system.user.BUserInfo":"class BUserInfo {public int id;}",
"top.niunaijun.blackbox.core.system.user.BUserManagerService":"""class BUserManagerService {
 public static BUserManagerService get(){return new BUserManagerService();}
 public static final java.util.List<BUserInfo> users=new java.util.ArrayList<>();
 public BUserInfo getUserInfo(int u){for(var info:users)if(info.id==u)return info;return null;}
 public java.util.List<BUserInfo> getUsers(){return users;}
}""",
"top.niunaijun.blackbox.core.system.pm.BPackageManagerService":"""class BPackageManagerService {
 public static BPackageManagerService get(){return new BPackageManagerService();}
 public static boolean installed=true;
 public boolean isInstalled(String p,int u){return installed && (u==7||u==8);}
}""",
"top.niunaijun.blackbox.core.system.ProcessRecord":"""class ProcessRecord {
 public int userId,bpid,pid,diagnosticNumber=1; public String museOwner; public String processName="com.facebook.aura";
 public String getPackageName(){return processName;}
 public ThreadDouble bActivityThread=new ThreadDouble();
 public static class ThreadDouble extends android.os.Binder {
  public int calls;
  public void bindApplication(){assert ++calls==1 : "remote re-init";} public android.os.IBinder asBinder(){return this;}
 }
}""",
"android.os.AsyncTask":"""class AsyncTask {
 public static long latency;
 public static boolean refuse,worker;
 public static final java.util.concurrent.Executor THREAD_POOL_EXECUTOR = r -> {
  if(refuse)throw new java.util.concurrent.RejectedExecutionException();
  if(latency>0)new Handler(Looper.getMainLooper()).postDelayed(()->{
   worker=true;
   try{r.run();}finally{worker=false;}
  },latency);
  else r.run();
 };
}""",
"android.os.Process":"class Process {public static long getStartElapsedRealtime(){return 0;}public static int myPid(){return 42;}public static int myUid(){return 1;}}",
"top.niunaijun.blackbox.core.system.BProcessManagerService":"""class BProcessManagerService {
 public static boolean free=true; public static int starts;
 public static ProcessRecord target;
 private static final Object mProcessLock=new Object();
 public static final java.util.List<ProcessRecord> mPidsSelfLocked=new java.util.ArrayList<>();
 public static BProcessManagerService get(){return new BProcessManagerService();}
 public boolean canRecoverMuse(int u,int slot){return free && u==7 && slot==0;}
 public ProcessRecord findProcessRecord(String p,String proc,int u){
  for(ProcessRecord r:mPidsSelfLocked)if(MuseProcesses.isMain(r,u))return r;
  return null;
 }
 public static void forget(){
  mPidsSelfLocked.remove(target);
  android.app.ActivityManager.processes.removeIf(i->i.pid==target.pid);
 }
 public ProcessRecord startProcessLocked(String p,String process,int user,int bpid,int pid){
  starts++; ProcessRecord r=new ProcessRecord();r.pid=100+starts;r.userId=user;r.bpid=bpid;
  r.museOwner=top.niunaijun.blackbox.DualPause.ownerOf(user);
  if(user==7)target=r;
  mPidsSelfLocked.add(r);
  android.app.ActivityManager.processes.add(new android.app.ActivityManager.RunningAppProcessInfo(r.pid,"p"+bpid));
  return r;
 }
 // PRODUCTION
}""",
"top.niunaijun.blackbox.proxy.ProxyService":'class ProxyService {public static String ACTION_KEEP_ALIVE="keep";}',
"top.niunaijun.blackbox.proxy.ProxyManifest":'class ProxyManifest {public static int FREE_COUNT=50; public static String getProxyService(int i){return "java.lang.Object";} public static String getProcessName(int i){return "p"+i;}}',
"top.niunaijun.blackbox.utils.compat.BuildCompat":"class BuildCompat {public static boolean isOreo(){return false;}}",
"android.os.Parcelable": "interface Parcelable {}",
"android.util.AtomicFile": """class AtomicFile {
 private final java.io.File path;
 public static int crash;
 public static final class Crash extends Error {}
 public AtomicFile(java.io.File f){path=f;}
 public java.io.File getBaseFile(){return path;}
 public java.io.FileInputStream openRead() throws java.io.IOException {return new java.io.FileInputStream(path);}
 public java.io.FileOutputStream startWrite() throws java.io.IOException {return new java.io.FileOutputStream(path);}
 public void finishWrite(java.io.FileOutputStream stream) throws java.io.IOException {
  stream.close();if(crash>0 && --crash==0)throw new Crash();
 }
 public void failWrite(java.io.FileOutputStream stream) {}
 public void delete(){path.delete();}
}""",
"top.niunaijun.blackbox.core.env.BEnvironment": """class BEnvironment {
 public static java.io.File getUserDir(int user){
   java.io.File f=new java.io.File(System.getProperty("test.dir"),"user-"+user); f.mkdirs(); return f;
 }
}""",
"android.os.IInterface": """interface IInterface {
 default IBinder asBinder(){return top.niunaijun.blackbox.BlackBoxCore.binder;}
}""",
"top.niunaijun.blackbox.core.system.pm.IBPackageManagerService": """interface IBPackageManagerService extends android.os.IInterface {
 boolean isInstalled(String pkg,int user);
}""",
"top.niunaijun.blackbox.fake.frameworks.BPackageManager": """class BPackageManager {
 public static boolean available=true;
 public android.os.IInterface getService(){
  if(!available||top.niunaijun.blackbox.BlackBoxCore.server==null)return null;
  return (top.niunaijun.blackbox.core.system.pm.IBPackageManagerService)((pkg,user) ->
   top.niunaijun.blackbox.BlackBoxCore.installed && (user==7 || (user==8 && Boolean.getBoolean("profiles"))) && pkg.equals("com.facebook.aura"));
 }
}""",
"android.os.IBinder": "interface IBinder { interface DeathRecipient {void binderDied();} void linkToDeath(DeathRecipient d,int flags) throws RemoteException; boolean unlinkToDeath(DeathRecipient d,int flags); boolean isBinderAlive(); boolean pingBinder(); }",
"android.os.Binder": "class Binder implements IBinder {public DeathRecipient watch; public void linkToDeath(DeathRecipient d,int flags){assert watch==null;watch=d;} public boolean unlinkToDeath(DeathRecipient d,int flags){assert d==watch;watch=null;return true;} public boolean live=true,responding=true; public boolean pingBinder(){return live&&responding;} public boolean isBinderAlive(){return live;}}",
"android.os.Looper": "class Looper {static final Looper MAIN=new Looper(); public static Looper myLooper(){return MAIN;} public static Looper getMainLooper(){return MAIN;}}",
"android.os.Build": "class Build {public static class VERSION_CODES {public static final int O=26, UPSIDE_DOWN_CAKE=34;} public static class VERSION { public static int SDK_INT=35; }}",
"android.os.Handler": """class Handler extends Binder {
 public interface Callback { boolean handleMessage(Message m); }
 Callback c;
 boolean async;
 public static Handler createAsync(Looper l){Handler h=new Handler(l);h.async=true;return h;}
 public static int asyncReads;
 public boolean sendMessageAtTime(Message m,long when){
   m.due=when;
   assert m.what==13;
   assert m.async;
   long cost=Messenger.beginDelay-(m.async?Messenger.barrier:0);
   return postDelayed(()->c.handleMessage(m),cost);
 }
 public static boolean fixedBusy,fold;
 public static int hold;
 public static long barrierUntil;
 public static boolean blocked;
 public Handler(Looper l){} public Handler(Looper l,Callback cb){c=cb;}
 public static Runnable timeout;
 public static boolean simulated; public static long timeoutLag,earlyLag,stableLag,secondLag,wakeLag;
 public static int queuedReads,queueCost,timerLag,secondDue,stepIndex;
 public static int foldLag;
 public static int[] traffic;
 public static int nextRead;
 public static long replayBase;
 public static int[] steps;
 public static int secondCost;
 private static class Work { long at; Runnable r; Work(Runnable r,long ms){this.at=SystemClock.now+ms;this.r=r;} }
 private static final java.util.ArrayList<Work> work=new java.util.ArrayList<>();
 public boolean postAtFrontOfQueue(Runnable r){ work.add(0,new Work(r,0));return true;}
 public boolean postDelayed(Runnable r,long ms){
  timeout=r;
  if(async){
   assert r.getClass().getName().endsWith("TabProbe$ColdRun");
   asyncReads++;
  }
  if(traffic!=null && r.getClass().getName().endsWith("TabProbe$ColdRun") && ms!=1500){
   // A replaced timer is never executed. Charge its lag only to
   // the surviving read and keep subsequent offsets aligned.
   if(nextRead==6 && ms==160)nextRead--;
   int at=nextRead++;
   assert at<traffic.length:at;
   ms+=traffic[at];
   if(fixedBusy && at==2)ms=Math.max(ms,replayBase+4620-SystemClock.now);
   if(fixedBusy && at==3)ms=Math.max(ms,replayBase+5292-SystemClock.now);
   if(fixedBusy && at==5)ms=Math.max(ms,replayBase+6845-SystemClock.now);
  }
  if(foldLag!=0 && r.getClass().getName().endsWith("TabProbe$ColdRun")){
   if(ms==114||ms==179||ms==214)ms+=foldLag;
   if(ms==1800 && foldLag==2)ms+=200;
   if(ms==1278)ms+=21;
   if(ms==1302)ms++;
  }
  if(hold>0 && ms==500){barrierUntil=SystemClock.now+500+hold;hold=0;}
  if(ms==180 && timerLag>0){ms+=timerLag;timerLag=0;}
  if(steps!=null && stepIndex<2 && async== (stepIndex==0) && r.getClass().getName().endsWith("TabProbe$ColdRun")
      && (ms==16||ms==160||ms==57||ms==201||ms==198||ms==149||ms==167||ms==206||ms==169)){
    if(fixedBusy)ms=stepIndex==0?149:167;
    ms+=steps[stepIndex++];
  }
  if(fold && ((ms==273 && secondDue==273)||ms==96) && stepIndex==2){
    ms=(fixedBusy?273:ms)+secondCost;secondDue=0;
  }
  if(ms==284 && steps!=null)ms+=14;
  if(secondDue>0 && ms==secondDue){ms+=secondCost;secondDue=0;}
  if(ms==250 && queuedReads>0){ms+=queueCost;queuedReads--;}
  // Delays to the second early read after a late first frame and traversal.
  if(wakeLag>0 && ((ms==81 && wakeLag==76)||(ms==152 && wakeLag==25))){ms+=wakeLag;wakeLag=0;}
  if(ms==220&&earlyLag>0){ms+=earlyLag;earlyLag=0;}
  if(ms==500&&stableLag>0){ms+=stableLag;stableLag=0;}
  if((!async||blocked) && barrierUntil>SystemClock.now+ms)ms=barrierUntil-SystemClock.now;
  if(simulated)work.add(new Work(r,ms+(ms==12000?timeoutLag:0)));
  return true;
 }
 public void removeCallbacks(Runnable r){work.removeIf(x->x.r==r);}
 public static void advance(long ms){
  long until=SystemClock.now+ms;
  for(int n=0;n<300;n++){
   Work next=null;
   for(Work x:work)if(x.at<=until && (next==null||x.at<next.at))next=x;
   if(next==null){SystemClock.now=until;return;}
   work.remove(next);
   SystemClock.now=Math.max(next.at,SystemClock.now);
   next.r.run();
  }
  throw new AssertionError("unbounded scheduling");
 }
}""",
"android.os.Messenger": """class Messenger {
 Handler h;
 public Messenger(Handler h){this.h=h;} public Messenger(IBinder b){h=(Handler)b;}
 public IBinder getBinder(){return h;}
 public static int beginDelay,readyDelay,gapMessages;
 public static String gapMode="";
 public static int commitDelay; public static boolean loseDone;
 public static boolean stall,dropCheck,badReady,deferCold,badDone,wrongCommit,negative; public static Runnable delayedCold;
 public static boolean holdPeer;
 public static Runnable peerPending;
 public static Runnable late,atCheck; public static boolean wrongLife;
 public static boolean compare,delayTab,chatOnly;
 public static int tamper,markTamper;
 public static boolean slowFirstAck,alterFirst;
 public static int barrier;
 public static Runnable tabReply,commit,change;
 public static boolean delayCommit;
 public static boolean dropReports,dropStarted,tamperStarted;
 public void send(Message m){
  if(dropReports && (m.what==3 || m.what==18))return;
  if(m.what==21 && dropStarted)return;
  if(m.what==21 && tamperStarted)m.b.putBinder("grant",new Binder());
  if(m.what==5 && holdPeer){
    assert peerPending==null;
    holdPeer=false;
    peerPending=()->h.c.handleMessage(m);
    return;
  }
  if(m.what==5 && wrongLife)m.b.putString("savedLife","wrong");
  if(m.what==5 && atCheck!=null){Runnable r=atCheck;atCheck=null;r.run();}
  if(dropCheck && m.what==5)return;
  if(negative && m.what==5){
    m.replyTo.send(Message.obtain(null,4,m.arg1,m.arg2));return;
  }
  if(m.what==13)gapMessages=0;
  if(m.what==13 && beginDelay>0){h.sendMessageAtTime(m,SystemClock.now);return;}
  if(m.what==14 && alterFirst)m.b.putLong("first",Long.MAX_VALUE);
  if(m.what==14 && readyDelay>0){h.postDelayed(()->h.c.handleMessage(m),readyDelay);return;}
  if(m.what==19){
    assert ++gapMessages<=5;
    if(gapMode.equals("badProof"))m.b.putBinder("challenge",new Binder());
    if(gapMode.equals("skip"))m.b.putInt("gapRead",4);
  }
  if(m.what==20){
   if(slowFirstAck){slowFirstAck=false;h.postDelayed(()->h.c.handleMessage(m),160);return;}
    if(gapMode.equals("lostAck"))return;
    if(gapMode.equals("wrongAck"))m.b.putBinder("resume",new Binder());
    if(gapMode.equals("slowAck")){h.postDelayed(()->h.c.handleMessage(m),280);return;}
  }
  if(m.what==16 && loseDone)return;
  if(m.what==15 && commitDelay>0){
   new Handler(Looper.getMainLooper()).postDelayed(()->h.c.handleMessage(m),commitDelay);return;
  }
  if(badDone && m.what==16)m.b.putBinder("challenge",new Binder());
  if(wrongCommit && m.what==15)m.b.putBinder("resume",new Binder());
  if(!h.pingBinder()) throw new IllegalStateException();
  if(badReady && m.what==14)m.b.putBinder("grant",new Binder());
  if(deferCold && m.what==15){delayedCold=()->h.c.handleMessage(m);return;}
  if(m.what==12){
    for(Object value:m.b.values())assert !(value instanceof CharSequence);
    if(markTamper==1)m.b.putBinder("markTicket",new Binder());
    if(markTamper==2)m.b.putBinder("resume",new Binder());
    if(markTamper==3)m.b.putBinder("process",new Binder());
    if(markTamper==4)m.b.putBinder("instance",new Binder());
    if(markTamper==5)m.b.putInt("markSelected",7);
    if(markTamper==6)m.b.putInt("markFlags0",0);
    if(markTamper==7)m.b.putInt("markCount",3);
    if(markTamper==8)m.b.putByteArray("mark1",m.b.getByteArray("mark0"));
  }
  if(m.what==10){
    if(tamper==10)m.b.putBinder("challenge",new Binder());
    if(tamper==11)m.b.putInt("tapSlot",1);
    if(tamper==15)m.b.putInt("returnTest",0);
    if(tamper==12)m.b.putBinder("seriesToken",new Binder());
    if(change!=null)change.run();
    commit=()->h.c.handleMessage(m);
    if(delayCommit)return;
  }
  if(m.what==7){
    compare=m.b.getInt("compare",0)==1;
    chatOnly=m.b.containsKey("chatSlot");
    if(chatOnly){
     assert compare && m.b.getInt("step",0)==5 && m.b.getInt("learn",1)==0;
     if(tamper==1)m.b.putBinder("prior",new Binder());
     if(tamper==2)m.b.putBinder("first",new Binder());
     if(tamper==3)m.b.putInt("chatSlot",1-m.b.getInt("chatSlot",0));
     if(tamper==4)m.b.putBinder("process",new Binder());
     if(tamper==13)m.b.putInt("returnTest",0);
     if(tamper==9)m.b.putBinder("resume",new Binder());
    }
  }
  if(compare && (m.what==7||m.what==8)){
    for(Object o:m.b.values())assert !(o instanceof byte[]);
    if(m.what==8){
     for(Object o:m.b.values())assert o instanceof Integer||o instanceof IBinder;
     assert !m.b.containsKey("candidate") && !m.b.containsKey("guard");
     if(chatOnly){
      assert !m.b.containsKey("checkpoint") && !m.b.containsKey("g00");
      if(tamper==5)m.b.putInt("chatSlot",1-m.b.getInt("chatSlot",0));
      if(tamper==6)m.b.putBinder("instance",new Binder());
      if(tamper==7)m.b.putInt("frameIndex",4);
      if(tamper==14)m.b.putInt("returnTest",0);
      if(tamper==8)m.b.putBinder("seriesToken",new Binder());
     }
     if(delayTab){tabReply=()->h.c.handleMessage(m);return;}
    }
  }
  if(stall && m.what==6){late=()->h.c.handleMessage(m);return;}
  h.c.handleMessage(m);
 }
}""",
"android.os.Bundle": """class Bundle extends java.util.HashMap<String,Object> {
 public Bundle(){} public Bundle(Bundle source){super(source);}
 public boolean containsKey(String key){return super.containsKey(key);}
 public long getLong(String k,long f){return (long)getOrDefault(k,f);}
 public void putLong(String k,long v){put(k,v);}
 public byte[] getByteArray(String k){return (byte[])get(k);}
 public void putByteArray(String k,byte[] v){put(k,v);}
 public IBinder getBinder(String k){return (IBinder)get(k);}
 public void putInt(String k,int v){put(k,v);}
 public int getInt(String k,int fallback){return (int)getOrDefault(k,fallback);}
 public void putString(String k,String v){put(k,v);}
 public String getString(String k){return (String)get(k);}
 public void putParcelable(String k,Parcelable value){put(k,value);}
 public Parcelable getParcelable(String k){return (Parcelable)get(k);}
 public void putBinder(String k,IBinder v){put(k,v);}
}""",
"android.os.Message": """class Message {
 public int what,arg1,arg2; public Messenger replyTo;
 public long due; public boolean async;
 public long getWhen(){return due;}
 public void setAsynchronous(boolean value){async=value;}
 Bundle b=new Bundle(); public Bundle getData(){return b;}
 public static Message obtain(Message m){
  Message copy=obtain(null,m.what,m.arg1,m.arg2);
  copy.b=new Bundle(m.b);copy.replyTo=m.replyTo;return copy;
 }
 public static Message obtain(Handler h,int w,int a,int b){
   Message m=new Message(); m.what=w;m.arg1=a;m.arg2=b;return m;
 }
}""",
"android.util.Log": r'''class Log {
 public static java.util.List<String> events=new java.util.concurrent.CopyOnWriteArrayList<>();
 public static int d(String t,String m){return 0;}
 public static int w(String t,String m){return 0;}
 public static int e(String t,String m){throw new AssertionError(m);}
 public static int e(String t,String m,Throwable ex){throw new AssertionError(ex);}
 public static int resumeCost;
 public static long completed=-1;
 public static java.util.List<String> timeline=new java.util.concurrent.CopyOnWriteArrayList<>();
 public static int i(String t,String m){
   if(t.equals("MuseDualGuard")){assert m.matches("checks=[0-9]+ wall_us=[0-9]+"):m;return 0;}
   if(t.equals("MuseDualScan")){
     assert m.matches("event=(initial|mid|late|end|commit|post) wall_ms=[0-9]+ cpu_ms=[0-9]+"):m;
     return 0;
   }
   if(t.equals("MuseDualPage")){
     assert m.matches("event=((created|resume|begin_received|resume_turn|window_focus) ms=[0-9]+|(reported|resume_exit|begin_queue|resume_turn|virtual_in|virtual_out|platform_out|focus_turn) ms=[0-9]+ resume_cpu_ms=[0-9]+)"):m;
     return 0;
   }
   if(t.equals("MuseDualQueue")){
     assert m.matches("event=(initial|mid|late|end|early|follow) wait_ms=[0-9]+ late_ms=[0-9]+ cpu_ms=[0-9]+ sleep_ms=[0-9]+"):m;
     return 0;
   }
   if(t.equals("MuseDualBoot")){assert m.matches("event=entry_created ms=[0-9]+"):m;return 0;}
   if(t.equals("MuseDualTime")){
     assert m.matches("event=(entry_parked|entry_existing|entry_preselected|idle_recheck|back_preselected|entry_revealed|back_restored|back_selected|back_disarmed|back_parked|back_changed|back_refused|link_ready_probe|dispatch|relay_reread|relay_check|relay_reply|gap_reply_wait|entry_read|pending_draft|proxy_returned|focus_race|init_reserved|review_conflict|review_prompt|credentials_inline|busy_gap|busy_pair|local_endpoints|hot_lookup|entry_focused|permit_worker|permit_verified|focus_timer|cards_complete|pair_checked|late_pair|gap_advanced|frame_queued|entry_focus_wait|relay_candidates|relay_joined|mid_sync|overlap_first|overlap_pair|stop_wait|stop_wait_end|permit_loaded|cards_first|hot_check|hot_confirmed|inspect_start|peer_verified|prepare_start|prepared|" +
       "consume_start|consumed|ready_received|begin_sent|guard_ready|probe_entry|key_wait|key_ready|candidate_done|mid_done|late_done|relay_verified|sample_mid|sample_late|sample_end|frame|commit|live_pair|live_peer|move|restored|service_wait|service_ready|cards_stable|launch|resumed|" +
       "begin|guest|focused|candidate|stable|action|positive|check_one|check_two|final_check|verified|bound|stop|" +
       "action_call|timer_failed|action_stalled|queue_stalled|sample_stalled|check_due|check_stop|action_false|action_return|" +
       "action_threw|after_scan|at_commit|before_commit|begin_failed|begin_invalid|commit_invalid|commit_timeout|deadline|" +
       "detached|done_received|done_sent|early_blank|early_idle|early_one|early_queued|early_stop|early_two|finish_stop|" +
       "focus_lost|guard_timeout|guest_stop|input|launch_timeout|lifecycle|link_died|link_disconnected|link_error|link_invalid|" +
       "link_null|link_or_guard|link_owner_lost|link_refused|link_timeout|link_wait|mark_conflict|mark_identity|mark_missing|" +
       "mark_role|mark_source|not_selected|page_attached|pair_changed|pending_review|post_changed|probe_error|probe_timeout|" +
       "gap_plain_zero|gap_plain_one|gap_page_zero|gap_page_one|gap_recovered|gap_timeout|gap_read|gap_wait|gap_no_reply|gap_invalid|" +
       "query_close|queue_failed|queue_late|refresh_failed|release_failed|released|renew_failed|reply_invalid|reply_late|" +
       "reply_timeout|rollback|sample_state|send_failed|stage_error|timeout_late|tags_pending|assigned_row|assigned_loading|row_grew|warm_recheck|walk_failed|window_changed) ms=[0-9]+"):m;
     timeline.add(m);
     if(resumeCost>0&&m.startsWith("event=resumed ")){android.os.SystemClock.now+=resumeCost;resumeCost=0;}
     return 0;
   }
   if(m.endsWith("event=cold_auto_selected")||m.endsWith("event=cold_auto_kept"))completed=android.os.SystemClock.now;
   assert (t.equals("MuseDual") || t.equals("MuseAudit")) &&
     (m.matches("(slot=[AB] )?event=[a-z_]+") ||
      (t.equals("MuseDual") && m.matches("event=card_counts total=[0-9]+ dual=[0-9]+ distinct=[0-9]+ a=[0-9]+ b=[0-9]+ fresh=[0-9]+ extra=[0-9]+ empty=[0-9]+ single=[0-9]+ other=[0-9]+ running=[0-9]+ proxy=[0-9]+ legacy=[0-9]+ duplicate=[0-9]+ reused=[0-9]+ mismatch=[0-9]+ unreadable=[0-9]+"))) : m;
   events.add(m); return 0;
 }
}''',
"android.widget.Toast": """class Toast { public static volatile int errors;
 public static Toast makeText(android.content.Context c,CharSequence t,int d){return new Toast();}
 public void cancel(){dismissed++;}
 public static int dismissed;
 public void show(){errors++;}
}""",
"android.content.Context": """class Context {
 public static final int BIND_AUTO_CREATE=1;
 public static int connects,closes;
 public static ServiceConnection connection;
 public static String linkMode="";
 public boolean bindService(Intent i,ServiceConnection c,int flags){
  assert flags==1 && i.cmp.type()==top.niunaijun.blackbox.ColdWindowService.class && connection==null;
  connection=c;connects++;
  if(linkMode.equals("denied"))return false;
  if(linkMode.equals("silent"))return true;
  Runnable attach=()->c.onServiceConnected(i.cmp,linkMode.equals("wrongLink")?new android.os.Binder():
     new top.niunaijun.blackbox.ColdWindowService().onBind(i));
  if(linkMode.equals("slowLink"))new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(attach,330);
  else attach.run();
  return true;
 }
 public void unbindService(ServiceConnection c){assert c==connection;closes++;connection=null;}

 public static android.app.ActivityManager am=new android.app.ActivityManager();
 public static android.content.pm.ShortcutManager pins=new android.content.pm.ShortcutManager();
 public java.io.File getNoBackupFilesDir(){return new java.io.File(System.getProperty("test.dir"));}
 public String getPackageName(){return "com.local.musespace";}
 public ContentResolver getContentResolver(){return null;}
 public Context getApplicationContext(){return this;}
 public <T>T getSystemService(Class<T> k){
  if(k==android.os.UserManager.class)return k.cast(new android.os.UserManager());
  if(k==android.app.KeyguardManager.class)return k.cast(new android.app.KeyguardManager());
  return k.cast(k.isInstance(am)?am:pins);
 }
}""",
"android.os.UserManager": "class UserManager {public static boolean unlocked=true;public boolean isUserUnlocked(){return unlocked;}}",
"android.app.KeyguardManager": "class KeyguardManager {public static boolean locked;public boolean isDeviceLocked(){return locked;}}",
"android.content.DialogInterface": """interface DialogInterface {
 interface OnClickListener {void onClick(DialogInterface d,int w);}
 interface OnCancelListener {void onCancel(DialogInterface d);}
}""",
"android.app.AlertDialog": """class AlertDialog implements android.content.DialogInterface {
 public static boolean accept;
 public static volatile int prompts; public static int choice;
 public static volatile String message,title,positive,neutral;
 public static Runnable during;
 public static boolean cancel;
 public static java.util.List<android.view.View.OnClickListener> presses=new java.util.ArrayList<>();
 android.content.DialogInterface.OnClickListener negative;
 public android.view.Window getWindow(){return new android.view.Window();}
 public boolean isShowing(){return true;}
 public void show(){
  prompts++;
  if(cancel)negative.onClick(this,0);
  else {
   if(during!=null){Runnable action=during;during=null;action.run();}
   presses.get(choice).onClick(new android.view.View());
  }
  presses.clear();
 }
 public void dismiss(){}
 public static class Builder {
  android.content.DialogInterface.OnClickListener yes,no;
  public Builder(android.content.Context c){}
  public Builder setTitle(CharSequence s){title=s.toString();return this;}
  public Builder setMessage(CharSequence s){message=s.toString();return this;}
  public Builder setItems(CharSequence[] items,android.content.DialogInterface.OnClickListener l){assert items.length==1;yes=l;return this;}
  public Builder setView(android.view.View v){presses.clear();return this;}
  public AlertDialog create(){AlertDialog d=new AlertDialog();d.negative=no;return d;}
  public Builder setOnCancelListener(android.content.DialogInterface.OnCancelListener l){return this;}
  public Builder setPositiveButton(CharSequence s,android.content.DialogInterface.OnClickListener l){positive=s.toString();yes=l;return this;}
  public Builder setNeutralButton(CharSequence s,android.content.DialogInterface.OnClickListener l){neutral=s.toString();return this;}
  public Builder setNegativeButton(CharSequence s,android.content.DialogInterface.OnClickListener l){no=l;return this;}
  public AlertDialog show(){prompts++;AlertDialog d=new AlertDialog();if((accept?yes:no)!=null)(accept?yes:no).onClick(d,0);return d;}
 }
}""",
"android.provider.Settings": """class Settings {
 public static class Global {public static int count=11;
 public static final String BOOT_COUNT="boot_count";
 public static int getInt(android.content.ContentResolver c,String n,int fallback){return count;}}
}""",
"android.content.ComponentName": """record ComponentName(Class<?> type) implements android.os.Parcelable {
 public String getPackageName(){return "com.local.musespace";}
 public String getClassName(){return type.getName();}
 public String flattenToString(){return type.getName();}
 public ComponentName(Context c,Class<?> t){this(t);}
 public ComponentName(String pkg,String cls){this(Object.class);}
}""",
"android.content.Intent": """class Intent {
 public static final int FLAG_ACTIVITY_RETAIN_IN_RECENTS=0x2000;
 public static final int FLAG_ACTIVITY_NEW_TASK=0x10000000, FLAG_ACTIVITY_MULTIPLE_TASK=0x8000000, FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS=0x800000,FLAG_ACTIVITY_NO_ANIMATION=0x10000,URI_INTENT_SCHEME=1;
 public static final String ACTION_MAIN="android.intent.action.MAIN",ACTION_VIEW="android.intent.action.VIEW";
 public String uri; public int uid=-1;
 public java.util.Map<String,String> extras=new java.util.HashMap<>();
 public Intent putExtra(String k,String v){extras.put(k,v);return this;}
 public String getStringExtra(String k){return extras.get(k);}
 public int getIntExtra(String k,int fallback){return k.equals("userId")?uid:fallback;}
 public String getDataString(){return uri;}
 public android.os.Bundle getExtras(){return null;}
 public static Intent parseUri(String s,int f){Intent i=new Intent(ACTION_VIEW);i.uri=s;return i;}
 public String toUri(int f){return uri;}
 public Intent setClassName(String pkg,String name){
    try{cmp=new ComponentName(Class.forName(name));return this;}catch(Exception e){throw new AssertionError(e);}
 }
 public String action,key; public int flags; public ComponentName cmp;
 public String pkg,type; public Intent selector;
 public String getPackage(){return pkg;} public String getType(){return type;}
 public java.util.Set<String> getCategories(){return null;}
 public Intent getSelector(){return selector;} public android.content.ClipData getClipData(){return null;}
 public Intent(Context c,Class<?> cls){cmp=new ComponentName(cls);}
 public int watch; public Intent putExtra(String k,int v){if(k.equals("userId"))uid=v;if(k.equals("mt22.guard"))watch=v;return this;} public Intent setIdentifier(String k){key=k;return this;}
 public Intent(String a){action=a;} public Intent setComponent(ComponentName c){cmp=c;return this;}
 public Intent setAction(String a){action=a;return this;}
 public String getAction(){return action;}
 public Intent setFlags(int f){flags=f;return this;} public int getFlags(){return flags;}
 public ComponentName getComponent(){return cmp;}
 public String getIdentifier(){return key;} public android.net.Uri getData(){return null;}
}""",
"android.content.pm.ShortcutInfo": """class ShortcutInfo {
 public String id,label; public android.content.Intent target;
 public String getId(){return id;} public android.content.Intent getIntent(){return target;}
 public String getPackage(){return "com.facebook.aura";}
 public CharSequence getShortLabel(){return label;}
 public CharSequence getLongLabel(){return null;}
 public boolean enabled=true; public boolean isEnabled(){return enabled;} public boolean isImmutable(){return false;}
 public static class Builder {
  ShortcutInfo i=new ShortcutInfo();
  public Builder(android.content.Context c,String id){i.id=id;}
  public Builder setActivity(android.content.ComponentName c){assert c.type().getSimpleName().equals("WelcomeActivity");return this;}
  public Builder setLongLabel(CharSequence s){return this;}
  public Builder setShortLabel(CharSequence label){i.label=label.toString();return this;}
  public Builder setIntent(android.content.Intent t){i.target=t;return this;}
  public Builder setIcon(android.graphics.drawable.Icon icon){return this;}
  public ShortcutInfo build(){return i;}
 }
}""",
"android.content.pm.ShortcutManager": """class ShortcutManager {
 public boolean enabled=true,update=true,ignore=false; public ShortcutInfo last;
 public int requests,updates;
 public java.util.Map<String,ShortcutInfo> saved=new java.util.HashMap<>();
 public int pinReads;
 public java.util.List<ShortcutInfo> getPinnedShortcuts(){pinReads++;return new java.util.ArrayList<>(saved.values());}
 public boolean updateShortcuts(java.util.List<ShortcutInfo> infos){
   if(!update) return false;
   if(ignore) return true;
   assert infos.size()==1;
   ShortcutInfo item=infos.get(0);
   assert saved.containsKey(item.id);
   updates++; last=item; saved.put(item.id,item); return true;
 }
 public boolean isRequestPinShortcutSupported(){return enabled;}
 public boolean requestPinShortcut(ShortcutInfo i,android.content.IntentSender cb){requests++;last=i;saved.put(i.id,i);return true;}
}""",
"android.graphics.Bitmap": """class Bitmap {public enum Config{ARGB_8888}
 public static Bitmap createBitmap(int x,int y,Config c){return new Bitmap();}
}""",
"android.graphics.drawable.Icon": "class Icon {public static Icon createWithAdaptiveBitmap(android.graphics.Bitmap b){return new Icon();}}",
"android.graphics.Color": "class Color {public static int rgb(int x,int y,int z){return 0;}}",
"android.graphics.Typeface": "class Typeface {public static Typeface DEFAULT_BOLD=new Typeface();}",
"android.graphics.Paint": """class Paint {public static final int ANTI_ALIAS_FLAG=1; public Paint(int flags){}public enum Align{CENTER}
 public void setTextAlign(Align a){} public void setColor(int c){} public void setTextSize(float f){}
 public Typeface setTypeface(Typeface t){return t;} public float ascent(){return 0;} public float descent(){return 0;}
}""",
"android.graphics.Canvas": """class Canvas {public void drawCircle(float x,float y,float r,Paint p){} public Canvas(Bitmap b){}public void drawColor(int c){}
 public void drawText(String s,float x,float y,Paint p){assert s.equals("A")||s.equals("B");}
}""",
"android.view.Display":"class Display { public static final int DEFAULT_DISPLAY=0; public int getDisplayId(){return 0;} }",
"android.view.ViewConfiguration":"""class ViewConfiguration { public static int getLongPressTimeout(){return 500;} }""",
"android.view.GestureDetector":"""class GestureDetector {
 public static class SimpleOnGestureListener {
  public boolean onDown(MotionEvent e){return false;}
  public boolean onScroll(MotionEvent a,MotionEvent b,float x,float y){return false;}
 }
 private final SimpleOnGestureListener listener;
 private MotionEvent start;
 public GestureDetector(android.content.Context c, SimpleOnGestureListener listener){this.listener=listener;}
 public void setOnDoubleTapListener(Object obj){}
 public void setIsLongpressEnabled(boolean enabled){}
 public boolean onTouchEvent(MotionEvent e){
    if(e.action==0){start=e;return listener.onDown(e);}
    return e.action==2 && Math.max(Math.abs(e.dx),Math.abs(e.dy))>8 && listener.onScroll(start,e,e.dx,e.dy);
 }
}""",
"android.view.MotionEvent":"""class MotionEvent {
 public static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3,ACTION_POINTER_DOWN=5;
 public static final int EDGE_LEFT=4;
 public int edges;
 public int getEdgeFlags(){return edges;}
 final int action;
 float dx,dy;long time;
 public MotionEvent(int n,float x,float y,long t){action=n;dx=x;dy=y;time=t;}
 public int getPointerCount(){return action==5?2:1;}
 public long getEventTime(){return time;}
 public MotionEvent(){this(1);} public MotionEvent(int n){action=n;}
 public int getActionMasked(){return action;}
}""",
"android.graphics.drawable.ColorDrawable":"""class ColorDrawable {
 public ColorDrawable(int color){}
 public void draw(android.graphics.Canvas c){}
 public void setBounds(int a,int b,int c,int d){}
}""",
"android.view.ViewOverlay":"""class ViewOverlay {
 public android.graphics.drawable.ColorDrawable cover;
 public void add(android.graphics.drawable.ColorDrawable d){assert cover==null;cover=d;}
 public void remove(android.graphics.drawable.ColorDrawable d){assert cover==d;cover=null;}
}""",
"android.window.OnBackInvokedCallback":"interface OnBackInvokedCallback {void onBackInvoked();}",
"android.window.OnBackInvokedDispatcher":"""class OnBackInvokedDispatcher {
 public static final int PRIORITY_DEFAULT=0;
 public OnBackInvokedCallback pending;
 public void registerOnBackInvokedCallback(int priority,OnBackInvokedCallback cb){
  assert priority==0 && pending==null;pending=cb;
 }
 public void unregisterOnBackInvokedCallback(OnBackInvokedCallback cb){assert pending==cb;pending=null;}
}""",
"android.view.KeyEvent":"class KeyEvent {}",
"android.view.Window":"""class Window {
 public View decor=new View();public View getDecorView(){return decor;}
 public interface Callback{
  default boolean dispatchTouchEvent(MotionEvent e){return true;}
  default boolean dispatchKeyEvent(KeyEvent e){return true;}
  default boolean dispatchGenericMotionEvent(MotionEvent e){return true;}
  default boolean dispatchTrackballEvent(MotionEvent e){return true;}
  default void onWindowFocusChanged(boolean focus){}
 }
 public int forwarded;
 public final Callback base=new Callback(){
  public boolean dispatchTouchEvent(MotionEvent e){forwarded++;return true;}
  public boolean dispatchKeyEvent(KeyEvent e){forwarded++;return true;}
 };
 public Callback callback=base;
 public void setCallback(Callback cb){callback=cb;}
 public Callback getCallback(){return callback;}
}""",
"androidx.appcompat.view.WindowCallbackWrapper":"""class WindowCallbackWrapper implements android.view.Window.Callback {
 final android.view.Window.Callback delegate;
 public final android.view.Window.Callback getWrapped(){return delegate;}
 public WindowCallbackWrapper(android.view.Window.Callback c){if(c==null)throw new IllegalArgumentException();delegate=c;}
 public boolean dispatchTouchEvent(android.view.MotionEvent e){return delegate.dispatchTouchEvent(e);}
 public boolean dispatchKeyEvent(android.view.KeyEvent e){return delegate.dispatchKeyEvent(e);}
 public boolean dispatchGenericMotionEvent(android.view.MotionEvent e){return delegate.dispatchGenericMotionEvent(e);}
 public boolean dispatchTrackballEvent(android.view.MotionEvent e){return delegate.dispatchTrackballEvent(e);}
 public void onWindowFocusChanged(boolean focus){delegate.onWindowFocusChanged(focus);}
}""",
"android.view.ViewTreeObserver":"""class ViewTreeObserver {
 public interface OnWindowAttachListener {void onWindowAttached(); void onWindowDetached();}
 public OnWindowAttachListener attachListener;
 public void addOnWindowAttachListener(OnWindowAttachListener l){assert attachListener==null;attachListener=l;}
 public void removeOnWindowAttachListener(OnWindowAttachListener l){if(attachListener==l)attachListener=null;}
 public interface OnWindowFocusChangeListener {void onWindowFocusChanged(boolean f);}
 public OnWindowFocusChangeListener listener;
 public boolean isAlive(){return true;}
 public void addOnWindowFocusChangeListener(OnWindowFocusChangeListener l){assert listener==null;listener=l;}
 public void removeOnWindowFocusChangeListener(OnWindowFocusChangeListener l){if(listener==l)listener=null;}
}""",
"android.util.DisplayMetrics":"""class DisplayMetrics {public float density=1;}""",
"android.content.res.Resources":"""class Resources {
 public android.util.DisplayMetrics getDisplayMetrics(){return new android.util.DisplayMetrics();}
}""",
"android.widget.LinearLayout":"""class LinearLayout extends android.view.View {
 public LinearLayout(android.content.Context c){}
 public void setOrientation(int n){}
 public void setPadding(int a,int b,int c,int d){}
 public android.content.res.Resources getResources(){return new android.content.res.Resources();}
 public void addView(android.view.View v){}
}""",
"android.widget.ScrollView":"""class ScrollView extends LinearLayout {
 public ScrollView(android.content.Context c){super(c);}
}""",
"android.widget.TextView":"""class TextView extends android.view.View {
 public TextView(android.content.Context c){}
 public void setText(CharSequence s){}
 public void setTextSize(float n){}
}""",
"android.widget.Button":"""class Button extends TextView {
 public Button(android.content.Context c){super(c);}
 public void setSingleLine(boolean f){}
 public void setFilterTouchesWhenObscured(boolean f){assert f;}
 public void setOnClickListener(OnClickListener listener){android.app.AlertDialog.presses.add(listener);}
}""",
"android.view.View":"""class View {
 public boolean inLayout; public boolean isInLayout(){return inLayout;} public boolean isLayoutRequested(){return false;} public boolean isLaidOut(){return true;}
 public interface OnLayoutChangeListener {void onLayoutChange(View v,int a,int b,int c,int d,int e,int f,int g,int h);}
 public ViewOverlay overlay=new ViewOverlay(); public ViewOverlay getOverlay(){return overlay;}
 public OnLayoutChangeListener layout;
 public void addOnLayoutChangeListener(OnLayoutChangeListener l){assert layout==null;layout=l;}
 public void removeOnLayoutChangeListener(OnLayoutChangeListener l){assert layout==l;layout=null;}
 public int getWidth(){return 720;} public int getHeight(){return 1768;}
 public android.content.res.Resources getResources(){return new android.content.res.Resources();}
 public interface OnClickListener {void onClick(View v);}
 public interface OnAttachStateChangeListener {void onViewAttachedToWindow(View v);void onViewDetachedFromWindow(View v);}
 public OnAttachStateChangeListener attachment;
 public final ViewTreeObserver observer=new ViewTreeObserver();
 public ViewTreeObserver getViewTreeObserver(){return observer;}
 public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){assert attachment==null;attachment=l;}
 public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){if(attachment==l)attachment=null;}
 public void focus(boolean value){focus=value;if(observer.listener!=null)observer.listener.onWindowFocusChanged(value);}
 public java.util.List<Long> queries=new java.util.ArrayList<>();
 public android.os.IBinder token=new android.os.Binder();
 public boolean focus=true;public Runnable frame;
 public android.view.accessibility.AccessibilityNodeInfo root=new android.view.accessibility.AccessibilityNodeInfo();
 public boolean hasWindowFocus(){return focus;} public View getRootView(){return this;}
 public boolean attached=true; public boolean isAttachedToWindow(){return attached;} public Display getDisplay(){return new Display();}
 public android.os.IBinder getWindowToken(){return token;}
 public android.view.accessibility.AccessibilityNodeInfo createAccessibilityNodeInfo(){
   queries.add(android.os.SystemClock.now);
   if(queries.size()>=2 && queries.size()<=4)android.os.SystemClock.now+=stepCost;
   if(costs!=null && queries.size()<costs.length)android.os.SystemClock.now+=costs[queries.size()];
   if(queries.size()==7)android.os.SystemClock.now+=android.os.Handler.secondLag;
   android.os.SystemClock.now+=scanLag;scanLag=0;
   return root;
 }
 public int frameDelay,scanLag,stepCost; public int[] costs;
 public void postOnAnimation(Runnable r){
   if(frameDelay>0)new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(r,frameDelay);
   else frame=r;
 }
 public boolean removeCallbacks(Runnable r){
   if(frame==r)frame=null;
   new android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacks(r);
   return true;
 }
}""",
"android.view.accessibility.AccessibilityNodeInfo":"""class AccessibilityNodeInfo {
 public static final int ACTION_CLICK=16, ACTION_ACCESSIBILITY_FOCUS=64, ACTION_CLEAR_ACCESSIBILITY_FOCUS=128;
 public boolean longPress,focusable,custom;
 public boolean isFocused(){return false;} public boolean isDismissable(){return false;}
 public boolean isContextClickable(){return false;} public boolean canOpenPopup(){return false;}
 public int clicks,mode,plainReads,tagReads; public boolean refuseTag;
 public static int total;
 public boolean visible=true;
 public Runnable refreshHook,actionHook,selectedHook;
 public boolean refresh(){ plainReads++; if(refreshHook!=null)refreshHook.run();return mode!=3; }
 public boolean performAction(int actionId, android.os.Bundle args){
  assert actionId==16 && args==null && action && clickable && enabled && !checked && !selected && visible;
  total++; clicks++; if(actionHook!=null)actionHook.run(); if(mode==2)throw new IllegalStateException();return mode==0;
 }
 public static class AccessibilityAction { public int getId(){return ACTION_CLICK;} }
 public static final String EXTRA="androidx.compose.ui.semantics.testTag";
 public String tag,name,resource; public int window=1,queries;
 public AccessibilityNodeInfo parent;
 public boolean sensitive,unknown,forbidDescription;
 public boolean isLongClickable(){return longPress;} public boolean isFocusable(){return focusable;}
 public CharSequence getClassName(){return "android.widget.ImageView";}
 public AccessibilityNodeInfo getParent(int flags){assert flags==0;return parent;}
 public boolean selected,checked,clickable,action,scroll,enabled=true;
 public int getWindowId(){return window;}
 public boolean isVisibleToUser(){return visible;} public boolean isAccessibilityDataSensitive(){return sensitive;}
 public boolean isEditable(){return false;} public boolean isPassword(){return false;}
 public boolean isScrollable(){return scroll;} public static class CollectionInfo { public int getRowCount(){return 1;} }
 public CollectionInfo group;
 public CollectionInfo getCollectionInfo(){return group;}
 public boolean isClickable(){return clickable;} public boolean isEnabled(){return enabled;}
 public boolean isCheckable(){return !unknown&&!selected && (resource!=null||tag!=null);}
 public boolean isChecked(){return checked;} public boolean isSelected(){if(selected&&selectedHook!=null)selectedHook.run();return selected;}
 public String getViewIdResourceName(){return resource;}
 public CharSequence getContentDescription(){assert !forbidDescription;return name;}
 public java.util.List<AccessibilityAction> getActionList(){if(custom)return java.util.List.of(new AccessibilityAction(){public int getId(){return 1234;}});return action?java.util.List.of(new AccessibilityAction()):java.util.List.of();}
 public android.os.Bundle data=new android.os.Bundle();
 public android.os.Bundle getExtras(){return data;}
 public java.util.List<String> getAvailableExtraData(){return tag!=null?java.util.List.of(EXTRA):java.util.List.of();}
 public boolean refreshWithExtraData(String k,android.os.Bundle b){assert k.equals(EXTRA); tagReads++; if(refuseTag)return false; data.putString(k,tag);return true;}
 public AccessibilityNodeInfo[] children={};
 public int getChildCount(){assert !scroll;return children.length;}
 public static Runnable beforeChild;
 public AccessibilityNodeInfo getChild(int i,int p){
   assert p==0;
   if(beforeChild!=null){Runnable action=beforeChild;beforeChild=null;action.run();}
   return children[i];
 }
 public boolean open,failQuery;
 public void setQueryFromAppProcessEnabled(android.view.View v,boolean enable){
  if(enable && failQuery)throw new IllegalStateException();
  assert enable!=open;open=enable;if(enable)queries++;
 }
}""",
"android.app.Activity": """class Activity extends android.content.Context {
 public final android.window.OnBackInvokedDispatcher backs=new android.window.OnBackInvokedDispatcher();
 public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher(){return backs;}
 public int parked,nativeBack;public boolean canPark=true;
 public boolean moveTaskToBack(boolean nonroot){assert !nonroot;if(canPark)parked++;return canPark;}
 public void onBackPressed(){nativeBack++;}
 public android.view.Window window=new android.view.Window();
 public static java.util.List<android.content.Intent> launched=new java.util.ArrayList<>();
 public void startActivity(android.content.Intent i){launched.add(i);}
 public android.view.Window getWindow(){return window;}
 public void onWindowFocusChanged(boolean value){}
 public boolean hasWindowFocus(){return window.decor.focus;}
 public boolean isInMultiWindowMode(){return false;}
 public boolean isInPictureInPictureMode(){return false;}
 public int task; public boolean dead,root=true; public volatile boolean finished;
 android.content.Intent intent;
 public int rootReads;
 public int getTaskId(){return task;} public boolean isTaskRoot(){rootReads++;return root;}
 public boolean isDestroyed(){return dead;} public boolean isFinishing(){return finished;}
 public boolean changing; public boolean isChangingConfigurations(){return changing;} public void finish(){finished=true;}
 public android.content.Intent getIntent(){return intent;} public void setIntent(android.content.Intent i){intent=i;}
 public android.content.ComponentName getComponentName(){return new android.content.ComponentName(getClass());}
}""",
"android.app.ActivityManager": """class ActivityManager {
 public static class RunningAppProcessInfo {
  public int pid,uid=1;public String processName;
  public RunningAppProcessInfo(int p,String n){pid=p;processName=n;}
 }
 public static final java.util.List<RunningAppProcessInfo> processes=new java.util.ArrayList<>();
 static {processes.add(new RunningAppProcessInfo(42,"daemon"));}
 public java.util.List<RunningAppProcessInfo> getRunningAppProcesses(){return processes;}
 public java.util.List<AppTask> tasks=new java.util.ArrayList<>();
 public java.util.List<Integer> moved=new java.util.ArrayList<>();
 public Runnable onRead;
 public int taskReads;
 public java.util.List<AppTask> getAppTasks(){taskReads++;if(onRead!=null)onRead.run();return tasks;}
 public static class RecentTaskInfo {
  public android.content.ComponentName topActivity,baseActivity,origActivity;
  public boolean visible;public boolean isVisible(){return visible;}
  public int taskId,numActivities=1; public boolean isRunning=true; public android.content.Intent baseIntent;
 }
 public class AppTask {
  public RecentTaskInfo info=new RecentTaskInfo(); public RecentTaskInfo getTaskInfo(){return info;}
  public int calls,removals; public boolean fail;
  public void finishAndRemoveTask(){removals++;if(fail)throw new IllegalArgumentException();tasks.remove(this);}
  public void moveToFront(){calls++;if(fail)throw new IllegalArgumentException();moved.add(info.taskId);}
 }
}""",
"androidx.lifecycle.Lifecycle": """class Lifecycle {
 public enum State {DESTROYED,INITIALIZED,CREATED,STARTED,RESUMED}
 public State getCurrentState(){return State.RESUMED;}
}""",
"androidx.lifecycle.LifecycleOwner": "interface LifecycleOwner {}",
"androidx.lifecycle.LifecycleCoroutineScope": """class LifecycleCoroutineScope implements kotlinx.coroutines.CoroutineScope {
 public kotlin.coroutines.CoroutineContext getCoroutineContext(){return kotlinx.coroutines.Dispatchers.getUnconfined();}
}""",
"androidx.lifecycle.LifecycleOwnerKt": """class LifecycleOwnerKt {
 public static LifecycleCoroutineScope getLifecycleScope(LifecycleOwner o){return new LifecycleCoroutineScope();}
}""",
"androidx.activity.ComponentActivity": """class ComponentActivity extends android.app.Activity implements androidx.lifecycle.LifecycleOwner {
 protected void onCreate(android.os.Bundle b){} protected void onNewIntent(android.content.Intent i){}
 protected void onResume(){} protected void onPause(){}
}""",
"top.niunaijun.blackbox.SpaceTrace": "class SpaceTrace {public static boolean shortcuts(){return true;} public static void event(String p,int u,String e,Object i){} public static boolean enabled(){return !Boolean.getBoolean(\"release.gate\");}}",
"top.niunaijun.blackbox.app.BActivityThread": """class BActivityThread {
 public static android.content.Context getApplication(){return new android.content.Context();}
 public static int user=7;
 public static int getUserId(){return user;} public static String getAppPackageName(){return "com.facebook.aura";}
}""",
"top.niunaijun.blackbox.core.system.am.IBActivityManagerService": """interface IBActivityManagerService extends android.os.IInterface {
 android.content.Intent prepareDualTask(int user,android.os.IBinder observer);
 android.os.IBinder claimDualTask(int task,android.os.IBinder observer);
 boolean setDualLink(int i,int u,String id,android.os.Bundle data);
 android.os.Bundle getDualLink(int i,int u,String id);
 int dualKeepAlive(int u,String owner,int op);
}""",
"top.niunaijun.blackbox.fake.frameworks.Manager": """class Manager<T extends android.os.IInterface>{
 public T getService(){
  if(top.niunaijun.blackbox.BlackBoxCore.waits>0){top.niunaijun.blackbox.BlackBoxCore.waits--;return null;}
  if(!top.niunaijun.blackbox.BlackBoxCore.ensureService())return null;
  return (T)new top.niunaijun.blackbox.BlackBoxCore();
 }
}""",
"top.niunaijun.blackbox.fake.frameworks.BActivityManager": """class BActivityManager extends Manager<top.niunaijun.blackbox.core.system.am.IBActivityManagerService> {}""",
"top.niunaijun.blackbox.BlackBoxCore": """class BlackBoxCore implements top.niunaijun.blackbox.core.system.am.IBActivityManagerService {
 public static boolean installed=true;
 public static top.niunaijun.blackbox.fake.frameworks.BPackageManager getBPackageManager(){
  return new top.niunaijun.blackbox.fake.frameworks.BPackageManager();
 }
 public static android.content.Context getContext(){return new android.content.Context();}
 public static top.niunaijun.blackbox.fake.frameworks.BActivityManager getBActivityManager(){return new top.niunaijun.blackbox.fake.frameworks.BActivityManager();}
 public static int prepares, waits; public static boolean stale;
 public static android.os.IBinder observer;
 public static Runnable during; public static String forcedKey;
 public android.content.Intent prepareDualTask(int user,android.os.IBinder o) {
  assert user==7 || (user==8 && Boolean.getBoolean("profiles"));
  prepares++;observer=o;
  if(during!=null)during.run();
  return new android.content.Intent(getContext(),top.niunaijun.blackbox.proxy.ProxyActivity.P0.class)
   .setFlags(0x18082000).setIdentifier(forcedKey!=null?forcedKey:"ms-dual-"+java.util.UUID.randomUUID());
 }
 public BlackBoxCore getService(){return this;}
 public static DualRelay server=new DualRelay();
 public static android.os.Binder binder=new android.os.Binder();
 public static int starts,coldDelay,lookups,serviceDelay;
 public static volatile boolean serviceDone;
 public static boolean ensureService(){
  lookups++;
  if(server==null){
    if(coldDelay-->0)return false;
    if(serviceDelay!=0){
     try{Thread.sleep(serviceDelay);}catch(InterruptedException e){throw new AssertionError(e);}
     serviceDone=true;
    }
    starts++;
    server=new DualRelay();binder=new android.os.Binder();
  }
  return true;
 }
 public static String getHostPkg(){return getContext().getPackageName();}
 public int dualKeepAlive(int u,String owner,int op){
  return top.niunaijun.blackbox.core.system.DaemonService.control(u,owner,op,server);
 }
 public boolean setDualLink(int i,int u,String id,android.os.Bundle data){return server.set(i,u,id,data);}
 public static int relayFault,relayReads;
 public android.os.Bundle getDualLink(int i,int u,String id){
  if(stale)throw new IllegalStateException();
  android.os.Bundle link=server.get(i,u,id);
  if(link!=null && relayFault!=0){
   relayReads++;
   if(relayFault==7)link.putByteArray("handoffTag",new byte[32]);
   if(relayFault==8)link.putString("key","ms-space-"+java.util.UUID.randomUUID());
   if(relayFault==9)link.putBinder("instance",new android.os.Binder());
   if(relayFault==10)link.putString("handoffLife",java.util.UUID.randomUUID().toString());
   if(relayFault==1)link.remove("originDigest");
   if(relayFault==2)link.putByteArray("originDigest",new byte[32]);
   if(relayFault==3)link.putBinder("originPm",new android.os.Binder());
   if(relayFault==4)link.putInt("originBoot",-1);
   if(relayFault==5)link.putInt("peerShape",5);
   if(relayFault==6 && relayReads==2)link.putBinder("instance",new android.os.Binder());
  }
  return link;
 }
 public android.os.IBinder claimDualTask(int task,android.os.IBinder observer){return observer;}
}""",
"top.niunaijun.blackbox.proxy.ProxyActivity":"class ProxyActivity { public static class P0 {} public static class P1 {} }",
pkg+".ShortcutActivity":"class ShortcutActivity extends android.app.Activity {}",
pkg+".MainActivity":"class MainActivity extends androidx.activity.ComponentActivity {public androidx.lifecycle.Lifecycle getLifecycle(){return new androidx.lifecycle.Lifecycle();}}",
pkg+".WelcomeActivity":"class WelcomeActivity extends android.app.Activity {}",
pkg+".AuraMainActivity":"class AuraMainActivity extends android.app.Activity {}",
}
test = r'''
import android.app.*;
import android.os.*;
import android.content.*;
import android.content.pm.*;
import android.widget.Toast;
import android.util.Log;
import top.niunaijun.blackbox.DualWatch;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualRelay;
import top.niunaijun.blackbox.app.BActivityThread;
import java.util.*;
import java.lang.reflect.*;
import static android.content.Context.*;

public class PinTest {
 static Class<?> slot;
 static Object[] slots;
 static MainActivity host=new MainActivity();
 static Object get(Object s,String name) throws Exception {return slot.getMethod("get"+name).invoke(s);}
 static class Pair {
  int index; Object s; DualState state; DualBinding binding;
  ActivityManager.AppTask task;
  AuraMainActivity guest=new AuraMainActivity();
  Pair(int n,int id) throws Exception {
   index=n;
   s=slots[n]=slot.getConstructor(int.class,int.class).newInstance(n,7);
   state=(DualState)get(s,"State");
   guest.task=id;
   DualWatch.attach(id,((Messenger)get(s,"Observer")).getBinder(),"ms-dual-"+new UUID(0,id));
   DualWatch.event(guest,1); DualWatch.event(guest,2); DualWatch.event(guest,3);
   assert state.phase==DualState.Phase.BACKGROUND;
   task=am.new AppTask();
   task.info.taskId=id; task.info.baseIntent=new Intent(host,Activity.class);
   task.info.baseIntent.key="ms-dual-"+new UUID(0,id);
   am.tasks.add(task);
   slot.getMethod("setKey",String.class).invoke(s,task.info.baseIntent.key);
   slot.getMethod("setProxy",ComponentName.class).invoke(s,task.info.baseIntent.cmp);
  }
  ShortcutInfo pin() throws Exception {
   DualLedger ledger=DualLedger.reserve(host,index,state.user,(UUID)get(s,"Owner"));
   binding=new DualBinding(index,state,(String)get(s,"Key"),get(s,"Proxy"),ledger);
   boolean existed=pins.saved.containsKey(ledger.id);
   assert DualPins.INSTANCE.publish(host,binding)==(existed?DualPins.Result.UPDATED:DualPins.Result.REQUESTED);
   slot.getMethod("setBinding",DualBinding.class).invoke(s,binding);
   Method retained=DualLab.class.getDeclaredMethod("retain",slot,DualBinding.class);
   retained.setAccessible(true);
   assert (boolean)retained.invoke(DualLab.INSTANCE,s,binding);
   assert pins.last.target.cmp.type()==DualEntryActivity.class;
   assert (pins.last.target.flags & 0x18800000)==0x18800000;
   return pins.last;
  }
  void resume() {
   assert state.phase==DualState.Phase.RESTORING;
   DualWatch.event(guest,2); DualWatch.event(guest,3);
   assert state.phase==DualState.Phase.BACKGROUND;
  }
 }
 static DualEntryActivity start(Intent i) {
  DualEntryActivity x=new DualEntryActivity(); x.setIntent(i); x.onCreate(null); x.onResume();
  if(!Messenger.stall)for(int t=0;t<2000 && !x.finished;t++) {
    try{Thread.sleep(10);}catch(Exception e){throw new AssertionError(e);}
  }
  return x;
 }
 static void reject(Intent i) {
  int before=am.moved.size(), errors=Toast.errors;
  assert start(i).finished;
  assert am.moved.size()==before && Toast.errors==errors+1;
 }
 public static void main(String[] args) throws Exception {
  slot=Class.forName(DualLab.class.getName()+"$Slot");
  Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
  slots=(Object[])f.get(null);
  if(args.length>0 && args[0].equals("manager")){
   Pair a=new Pair(0,41), b=new Pair(1,42);
   ShortcutInfo A=a.pin(), B=b.pin();
   assert am.tasks.size()==2;
   DualLab.INSTANCE.recordBaseline(host,8,()->true);
   assert top.niunaijun.blackbox.DualAudit.load(host)==null;
   DualLab.INSTANCE.recordBaseline(host,7,()->true);
   for(int t=0;t<300 && Toast.errors<2;t++)Thread.sleep(10);
   assert Log.events.contains("event=baseline_saved"):Log.events;
   assert top.niunaijun.blackbox.DualAudit.load(host).length==2;
   assert am.moved.isEmpty() && pins.requests==2 && pins.updates==0;
   System.out.println("PASS real recordBaseline: wrong user denied, both original home instances confirmed, no move");
   // A second manager cannot take over while the first observer is still reachable.
   slots[0]=slots[1]=null;
   reject(A.target);reject(B.target);
   assert am.moved.isEmpty();
   for(Pair pair:List.of(a,b)){
    Binder old=(Binder)((Messenger)get(pair.s,"Observer")).getBinder();
    old.responding=false;  // simulate stale positive isBinderAlive on old observer
    DualWatch.event(pair.guest,2);DualWatch.event(pair.guest,3);
   }
   reject(new Intent(host,DualEntryActivity.class).setAction(A.target.action+"extra"));
   pins.saved.remove(A.id);reject(A.target);pins.saved.put(A.id,A);
   BActivityThread.user=8;reject(B.target);BActivityThread.user=7;
   a.task.info.baseIntent.key="ms-dual-other";reject(A.target);a.task.info.baseIntent.key="ms-dual-"+new UUID(0,41);
   assert am.moved.isEmpty();
   for(Pair pair:List.of(a,b,a,b)){
    assert start(pair==a?A.target:B.target).finished;
    assert slots[pair.index]!=null;
    pair.s=slots[pair.index];
    pair.state=(DualState)get(pair.s,"State");
    assert pair.state.instance==pair.binding.instance && pair.state.process==pair.binding.process;
    pair.resume();
   }
   assert am.moved.equals(List.of(41,42,41,42));
   assert pins.requests==2 && pins.updates==0 && am.tasks.size()==2;
   assert Log.events.stream().filter(e->e.endsWith("event=reconnected")).count()==2;
   System.out.println("PASS manager loss, both original guest instances rejoined, 4/4, two unchanged tasks, no icon updates");
   for(Pair pair:List.of(a,b)){
     ((Binder)((Messenger)get(pair.s,"Observer")).getBinder()).live=false;
     slots[pair.index]=null;
   }
   DualWatch.event(a.guest,4);
   reject(A.target);
   assert start(B.target).finished;
   b.state=(DualState)get(slots[1],"State"); b.resume();
   assert am.moved.equals(List.of(41,42,41,42,42));
   ((Binder)((Messenger)get(slots[1],"Observer")).getBinder()).live=false;
   slots[1]=null;
   BlackBoxCore.server=new DualRelay();
   reject(B.target);
   assert am.tasks.size()==2;
   System.out.println("PASS second manager death, lost A denied, B rejoined, service restart without proof denied");
   return;
  }
  if(args.length>0){
   java.nio.file.Path model=host.getNoBackupFilesDir().toPath().resolve("mock-launcher");
   if(args[0].equals("save")){
    Pair original=new Pair(0,23);
    ShortcutInfo saved=original.pin();
    java.nio.file.Files.write(model, List.of(saved.id,saved.target.action));
    assert pins.requests==1;
    return;
   }
   // Run in another JVM. Only the launcher mock, user marker and durable files survive.
   List<String> lines=java.nio.file.Files.readAllLines(model);
   ShortcutInfo prior=new ShortcutInfo();
   prior.id=lines.get(0);prior.target=new Intent(host,DualEntryActivity.class).setAction(lines.get(1));
   pins.saved.put(prior.id,prior);
   assert DualLedger.read(host,0).id.equals(prior.id);
   reject(prior.target);
   Pair fresh=new Pair(0,23);
   reject(prior.target);
   assert am.moved.isEmpty();
   ShortcutInfo rebound=fresh.pin();
   assert pins.requests==0 && pins.updates==1 && rebound.id.equals(prior.id);
   assert !rebound.target.action.equals(prior.target.action);
   reject(prior.target);
   assert start(rebound.target).finished;fresh.resume();
   assert am.moved.equals(List.of(23));
   System.out.println("PASS separate JVMs: no cold restore, explicit same-icon repair, stale tap rejected");
   return;
  }
  Pair a=new Pair(0,111), b=new Pair(1,112);
  ShortcutInfo A=a.pin(), B=b.pin();
  assert !A.id.equals(B.id) && !A.target.action.equals(B.target.action) && !A.label.equals(B.label);
  for(Pair p:List.of(a,b,a,b)){
   assert start(p==a?A.target:B.target).finished; p.resume();
  }
  assert am.moved.equals(List.of(111,112,111,112));
  assert Log.events.stream().filter(x->x.endsWith("event=restored")).count()==4;
  System.out.println("PASS actual pin and entry code, A/B/A/B, distinct IDs, actions, labels, restored only after resume");
  Messenger.stall=true;
  DualEntryActivity x=start(A.target);
  assert !x.finished; Messenger.stall=false;
  x.onNewIntent(B.target); assert x.finished;
  Messenger.late.run(); b.resume();
  assert am.moved.equals(List.of(111,112,111,112,112));
  Messenger.stall=true;
  x=start(A.target);x.onPause();Messenger.late.run();Messenger.stall=false;
  assert am.moved.size()==5;
  System.out.println("PASS re-delivery while awaiting confirmation, canceled and late replies");
  Messenger.stall=true;
  x=start(A.target);
  assert !x.finished;
  ShortcutInfo second=a.pin();
  Messenger.stall=false; Messenger.late.run();
  assert x.finished && am.moved.size()==5;
  System.out.println("PASS rebind during an outstanding instance check");
  assert second.id.equals(A.id) && !second.target.action.equals(A.target.action); reject(A.target);
  assert pins.requests==2 && pins.updates==1;
  assert second.target.action.startsWith("com.local.musespace.RESTORE.mt3-A-");
  String diag=second.target.action.replace("com.local.musespace.RESTORE.","com.local.musespace.spacetrace.RESTORE.");
  assert !DualBinding.forSlot(diag,0);
  reject(new Intent(host,DualEntryActivity.class).setAction(diag));
  reject(new Intent(host,DualEntryActivity.class).setAction("com.local.musespace.RESTORE.mt2-A-old"));
  pins.update=false; assert DualPins.INSTANCE.publish(host,a.binding)==DualPins.Result.FAILED; pins.update=true;
  pins.ignore=true;
  DualBinding attempted=new DualBinding(0,a.state,a.binding.key,a.binding.proxy,a.binding.icon);
  assert DualPins.INSTANCE.publish(host,attempted)==DualPins.Result.FAILED;
  assert pins.requests==2; pins.ignore=false;
  try { DualLedger.reserve(host,0,8,DualLedger.scope(8,true)); throw new AssertionError(); }
  catch(java.io.IOException expected) {}
  System.out.println("PASS persistent ID, rotated action, legacy, throttled and ignored updates, cross-user reserve");
  reject(new Intent(host,DualEntryActivity.class));
  reject(new Intent(host,DualEntryActivity.class).setAction(second.target.action).setFlags(0x100000));
  assert !a.binding.matches(a.binding,second.target.action,1,a.state,a.binding.key,a.binding.proxy);
  assert !a.binding.matches(a.binding,second.target.action,0,b.state,a.binding.key,a.binding.proxy);
  assert !a.binding.confirms(111,8,a.state.process,a.state.instance);
  assert !a.binding.confirms(111,7,new Object(),a.state.instance);
  assert !a.binding.confirms(111,7,a.state.process,b.state.instance);
  assert !a.binding.confirms(112,7,a.state.process,a.state.instance);
  BActivityThread.user=8; reject(second.target); BActivityThread.user=7;
  Messenger.stall=true;
  x=start(second.target);
  assert !x.finished;
  for(int t=0;t<60&&!x.finished;t++) Thread.sleep(50);
  assert x.finished && am.moved.size()==5;
  Messenger.stall=false;Messenger.late.run();assert am.moved.size()==5;
  System.out.println("PASS missing guest reply, timeout, late response");
  a.guest.dead=true;reject(second.target);a.guest.dead=false;
  a.guest.root=false;reject(second.target);a.guest.root=true;
  ((Binder)a.state.process).live=false;reject(second.target);((Binder)a.state.process).live=true;
  am.tasks.remove(a.task); reject(second.target); am.tasks.add(a.task);
  am.tasks.add(a.task);reject(second.target);am.tasks.remove(a.task);
  a.task.info.numActivities=2; reject(second.target); a.task.info.numActivities=1;
  a.task.info.isRunning=false; reject(second.target); a.task.info.isRunning=true;
  a.task.info.baseIntent.key="other";reject(second.target);a.task.info.baseIntent.key=a.binding.key;
  a.task.info.baseIntent.cmp=new ComponentName(MainActivity.class);reject(second.target);
  assert am.moved.size()==5;
  assert start(B.target).finished;b.resume();
  System.out.println("PASS stale generation, unsupported pin, bad intent, user/process/instance, dead/missing/ambiguous/wrong task, independent B");
  DualWatch.event(a.guest,4); reject(second.target);
  am.tasks.remove(a.task);
  assert start(B.target).finished; b.resume();
  Pair fixed=new Pair(0,121); reject(second.target);
  ShortcutInfo fixedPin=fixed.pin();
  assert fixedPin.id.equals(A.id) && pins.requests==2;
  assert pins.saved.get(B.id)==B;
  reject(second.target);
  assert start(fixedPin.target).finished; fixed.resume();
  assert start(B.target).finished;b.resume();
  assert am.moved.subList(6,9).equals(List.of(112,121,112));
  System.out.println("PASS swipe A, B survives, independent A repair and original B unchanged");
  // Guest death: both endpoints die, but both stable icon records survive.
  ((Binder)fixed.state.process).live=false;reject(fixedPin.target);reject(B.target);
  ((Binder)fixed.state.process).live=true;
  // Manager death: lose all RAM even though task records and pinned IDs remain.
  slots[0]=slots[1]=null;
  reject(B.target);reject(fixedPin.target);
  assert DualLedger.read(host,0).id.equals(A.id) && DualLedger.read(host,1).id.equals(B.id);
  assert new java.io.File(host.getNoBackupFilesDir(),"mt3-A").length()==44;
  am.tasks.clear();reject(second.target);
  System.out.println("PASS guest and manager loss, empty tasks, no restore based on disk or task number");
  Pair replacement=new Pair(0,111); ShortcutInfo next=replacement.pin();
  reject(second.target);reject(A.target);
  assert start(next.target).finished;
  int count=Toast.errors;
  Handler.timeout.run();
  assert Toast.errors==count+1;
  reject(next.target);
  assert am.moved.size()==10;
  Pair newB=new Pair(1,119);ShortcutInfo bp=newB.pin();
  assert bp.id.equals(B.id);reject(B.target);assert start(bp.target).finished;newB.resume();
  DualLedger.forget(host,0);reject(next.target);
  assert DualLedger.read(host,0)==null && DualLedger.read(host,1).id.equals(B.id);
  DualLedger other=DualLedger.reserve(host,0,7,DualLedger.scope(7,false));
  assert !other.id.equals(A.id);
  pins.enabled=false;
  assert DualPins.INSTANCE.publish(host,new DualBinding(0,newB.state,newB.binding.key,newB.binding.proxy,other))==DualPins.Result.FAILED;
  pins.enabled=true;
  assert start(bp.target).finished;newB.resume();
  java.io.File owner=new java.io.File(host.getNoBackupFilesDir(),"user-7/.mt3-owner");
  assert owner.delete();reject(bp.target);assert !owner.exists();
  UUID changed=DualLedger.scope(7,true);reject(bp.target);
  try{DualLedger.reserve(host,1,7,changed);throw new AssertionError();}catch(java.io.IOException expected){}
  assert pins.requests==2;
  java.nio.file.Files.write(new java.io.File(host.getNoBackupFilesDir(),"mt3-B").toPath(),new byte[]{0});
  reject(bp.target);
  System.out.println("PASS reboot repair, same ID without repin, peer invalid, per-slot unlink, recycled user, corrupted file");
  System.out.println("PASS lost, reset, same task ID reused, missing resume timeout, log field restrictions");
 }
}'''
audit_test = r'''
import android.app.*;
import android.content.*;
import android.content.pm.ShortcutInfo;
import android.provider.Settings;
import android.util.Log;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.DualAudit;

class AuditTest {
 static final Context host=new Context();
 static final ActivityManager am=Context.am;
 static final DualReport report=DualReport.INSTANCE;
 static final List<String> events=Log.events;
 static void seen(String s){assert events.contains("slot=A event="+s):events;}
 public static void main(String[] args)throws Exception{
  String mode=args[0];
  boolean seed="seed".equals(mode);
  UUID scope=DualLedger.scope(7,seed);
  DualLedger[] icons=new DualLedger[2];
  DualAudit.Entry[] entries=new DualAudit.Entry[2];
  Path file=host.getNoBackupFilesDir().toPath().resolve("mt5-task-comparison");
  for(int i=0;i<2;i++){
   DualLedger item=icons[i]=seed?DualLedger.reserve(host,i,7,scope):DualLedger.read(host,i);
   String action=DualBinding.prefix(item.id)+"test";
   ShortcutInfo pin=new ShortcutInfo();
   pin.id=item.id;
   pin.target=new Intent(host,DualEntryActivity.class).setAction(action);
   Context.pins.saved.put(pin.id,pin);
   ActivityManager.AppTask card=am.new AppTask();
   card.info.taskId=23+i;
   Intent base=card.info.baseIntent=new Intent(host,Activity.class);
   base.key="ms-dual-"+new UUID(0,1+i);
   am.tasks.add(card);
   entries[i]=DualAudit.capture(host,item.id,scope.toString(),7,action,base.key,base.cmp,23+i);
  }
  Intent proxy=am.tasks.get(0).info.baseIntent;
  Intent target=new Intent(host,AuraMainActivity.class);
  AuraMainActivity root=new AuraMainActivity();
  root.task=23;root.setIntent(target);
  if(seed){
   assert DualAudit.load(host)==null;
   DualAudit.wrapper(proxy,true,true,true,false);
   DualAudit.associate(proxy,target,23,7);
   DualAudit.create(root,false);
   assert events.isEmpty();
   try{DualAudit.save(host,entries[0],entries[0]);throw new AssertionError();}catch(java.io.IOException expected){}
   DualAudit.save(host,entries[0],entries[1]);
   byte[] data=Files.readAllBytes(file);
   String raw=new String(data,java.nio.charset.StandardCharsets.ISO_8859_1);
   assert data.length==420 && !raw.contains(proxy.key) && !raw.contains(scope.toString())
      && !raw.contains(icons[0].id) && !raw.contains("RESTORE");
   DualAudit.phase(root,DualAudit.Phase.SAVE_RETURN);
   seen("save_return");
  }
  DualAudit.Entry a=DualAudit.load(host)[0];
  assert a.owner(icons[0].id,scope.toString(),7) && !a.owner(icons[0].id,scope.toString(),8);
  boolean reboot="reboot".equals(mode);
  if(reboot)Settings.Global.count++;
  report.describe(host,7);
  seen(reboot?"boot_changed":"boot_same");seen("pin_same");seen("card_same_single");
  assert events.contains("slot=B event=card_same_single");
  Settings.Global.count=-1;
  assert "unknown".equals(a.reboot(host,icons[0].id));
  events.clear();
  report.describe(host,8);seen("owner_unverified");assert events.size()==2;
  ShortcutInfo pin=Context.pins.saved.remove(icons[0].id);
  assert "missing".equals(report.pinned(host,icons[0],a));
  Context.pins.saved.put(pin.id,pin);
  pin.target.action+="x";
  assert "changed".equals(report.pinned(host,icons[0],a));
  ActivityManager.AppTask card=am.tasks.get(0);
  card.info.taskId=37;
  assert "other_single".equals(report.card(host,a));
  card.info.taskId=23;card.info.numActivities=0;
  assert "same_inactive".equals(report.card(host,a));
  card.info.numActivities=2;
  assert "same_multiple".equals(report.card(host,a));
  am.tasks.add(card);
  assert "ambiguous".equals(report.card(host,a));
  am.tasks.remove(2);
  String key=proxy.key;
  proxy.key="ms-dual-"+UUID.randomUUID();
  assert "unlisted".equals(report.card(host,a));
  proxy.key=key;
  assert !a.card(key,new ComponentName(host,AuraMainActivity.class));
  events.clear();
  DualAudit.associate(proxy,target,23,8);
  DualAudit.create(root,true);
  assert events.isEmpty();
  DualAudit.wrapper(proxy,false,false,false,true);seen("wrapper_no_info");
  DualAudit.wrapper(proxy,true,false,false,true);seen("wrapper_no_target");
  DualAudit.wrapper(proxy,true,true,false,true);seen("wrapper_no_record");
  DualAudit.wrapper(proxy,true,true,true,true);seen("wrapper_unbound");
  DualAudit.associate(proxy,target,23,7);seen("wrapper_dispatch");
  events.clear();
  root.setIntent(new Intent(host,AuraMainActivity.class));
  DualAudit.create(root,true);
  root.setIntent(target);root.task=99;
  DualAudit.create(root,true);
  assert events.isEmpty();
  DualAudit.associate(proxy,target,99,7);
  DualAudit.create(root,false);seen("root_changed_number");seen("create_state_absent");
  DualAudit.phase(root,DualAudit.Phase.DESTROY);
  root.task=23;
  DualAudit.associate(proxy,target,23,7);
  DualAudit.create(root,true);seen("root_same_number");seen("create_state_present");
  DualAudit.phase(root,DualAudit.Phase.RESTORE_RETURN);seen("restore_return");
  DualAudit.phase(root,DualAudit.Phase.RESUME_RETURN);seen("resume_return");seen("resume_after_create");
  DualAudit.phase(root,DualAudit.Phase.RESUME_RETURN);seen("resume_existing");
  if(reboot){
   byte[] bytes=Files.readAllBytes(file);bytes[6]^=1;Files.write(file,bytes);
   assert DualAudit.load(host)==null;
   DualAudit.clear(host);assert !Files.exists(file);
   events.clear();
   DualAudit.phase(root,DualAudit.Phase.SAVE_RETURN);
   assert events.isEmpty();
  }
  assert am.moved.isEmpty() && Context.pins.requests==0 && Context.pins.updates==0;
  System.out.println("PASS audit "+mode+" JVM: comparison only, lifecycle, scope, no pin/task mutation");
 }
}
'''
for path in (app/"DualReport.kt", core/"DualAudit.java"):
    body = path.read_text()
    for forbidden in ("Bundle","getExtras(","getData(","moveToFront(","startActivity(","updateShortcuts(","requestPinShortcut("):
        assert forbidden not in body, (path, forbidden)
trial_test = r'''
import android.app.ActivityManager;
import android.content.*;
import android.content.pm.ShortcutInfo;
import android.provider.Settings;
import android.util.Log;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualAudit;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import java.nio.file.*;
import java.util.*;

class TrialTest {
 static final MainActivity host=new MainActivity();
 static final ActivityManager am=Context.am;
 static final DualTrial trial=DualTrial.INSTANCE;
 static final List<String> events=Log.events;
 static final String muse="com.facebook.aura";
 static void diagnosticMatrix(Intent original, String label) {
  String prefix="slot="+label+" event=";
  int initial=original.flags;
  for(int bits=0;bits<64;bits++){
   boolean info=(bits&1)!=0,target=(bits&2)!=0,record=(bits&4)!=0;
   boolean unbound=(bits&8)!=0,retained=(bits&16)!=0,state=(bits&32)!=0;
   original.flags=retained?initial:initial&~Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS;
   List<String> expected=new ArrayList<>();
   expected.add(prefix+(!info?"wrapper_no_info":!target?"wrapper_no_target":
       !record?"wrapper_no_record":unbound?"wrapper_unbound":"wrapper_bound"));
   if(retained && !info){
    expected.add(prefix+(target?"wrapper_target_present":"wrapper_target_absent"));
    expected.add(prefix+(record?"wrapper_record_present":"wrapper_record_absent"));
   }
   if(retained){
    expected.add(prefix+(state?"shell_state_present":"shell_state_absent"));
    expected.add(prefix+"wrapper_shell_finish");
   }
   events.clear();
   DualAudit.wrapper(original,info,target,record,unbound);
   if(DualAudit.retained(original))DualAudit.shell(original,state);
   assert events.equals(expected):label+" "+bits+" "+events;
   Intent other=new Intent(host,ProxyActivity.P0.class);
   other.flags=original.flags;other.key="ms-dual-"+new UUID(0,99);
   events.clear();
   DualAudit.wrapper(other,info,target,record,unbound);
   DualAudit.shell(other,state);
   other.key=original.key;other.cmp=new ComponentName(host,ProxyActivity.P1.class);
   DualAudit.wrapper(other,info,target,record,unbound);
   DualAudit.shell(other,state);
   assert events.isEmpty():events;
  }
  original.flags=initial;
  System.out.println("PASS "+label+" 64 combinations, exact event sequence, unmatched identifier/component silent");
 }
 static void stop(int user,int index,String expected) {
  int moves=am.moved.size();
  DualTrial.Check check=trial.inspect(host,user,index);
  String result=trial.submit(host,user,index,check,()->true);
  assert expected.equals(result):result;
  assert moves==am.moved.size();
 }
 public static void main(String[] args)throws Exception {
  boolean seed=args[0].equals("seed");
  UUID owner=DualLedger.scope(7,seed);
  DualLedger[] icons=new DualLedger[2];
  DualAudit.Entry[] old=new DualAudit.Entry[2];
  Path file=host.getNoBackupFilesDir().toPath().resolve("mt5-task-comparison");
  for(int i=0;i<2;i++){
   DualLedger icon=icons[i]=seed?DualLedger.reserve(host,i,7,owner):DualLedger.read(host,i);
   ShortcutInfo pin=new ShortcutInfo();
   pin.id=icon.id;
   String action=DualBinding.prefix(icon.id)+new UUID(10,17+i);
   pin.target=new Intent(host,DualEntryActivity.class).setAction(action);
   Context.pins.saved.put(pin.id,pin);
   ActivityManager.AppTask card=am.new AppTask();
   card.info.taskId=63+i;
   card.info.isRunning=false;card.info.numActivities=0;
   Intent base=card.info.baseIntent=new Intent(host,ProxyActivity.P0.class);
   base.key="ms-dual-"+new UUID(0,2+i);base.flags=0x18082000;
   am.tasks.add(card);
   if(seed)old[i]=DualAudit.capture(host,icon.id,owner.toString(),7,action,base.key,base.cmp,63+i);
  }
  if(seed){
   DualAudit.save(host,old[0],old[1]);
   assert Files.size(file)==420;
   System.out.println("PASS persisted pre-upgrade baseline, owner and original pin IDs");
   return;
  }
  byte[] baseline=Files.readAllBytes(file);
  ActivityManager.AppTask A=am.tasks.get(0),B=am.tasks.get(1);
  ShortcutInfo pin=Context.pins.saved.get(icons[0].id);
  Intent base=A.info.baseIntent;
  String key=base.key,token=pin.target.action;
  ComponentName cmp=base.cmp;
  PauseChecks.run(host,icons,owner.toString(),A,B);
  stop(7,0,"boot");Settings.Global.count=-1;stop(7,0,"boot");Settings.Global.count=12;
  stop(8,0,"owner");stop(7,2,"context");
  top.niunaijun.blackbox.fake.frameworks.BPackageManager.available=false;
  stop(7,0,"installation");
  top.niunaijun.blackbox.fake.frameworks.BPackageManager.available=true;
  BlackBoxCore.installed=false;stop(7,0,"installation");BlackBoxCore.installed=true;
  Context.pins.saved.remove(pin.id);stop(7,0,"pin");Context.pins.saved.put(pin.id,pin);
  pin.enabled=false;stop(7,0,"pin");pin.enabled=true;
  pin.target.action+="changed";stop(7,0,"pin");pin.target.action=token;
  pin.target.cmp=cmp;stop(7,0,"pin");pin.target.cmp=new ComponentName(host,DualEntryActivity.class);
  am.tasks.remove(A);stop(7,0,"missing");am.tasks.add(A);
  am.tasks.add(A);stop(7,0,"ambiguous");am.tasks.remove(2);
  String other=B.info.baseIntent.key;
  B.info.baseIntent.key=key;stop(7,0,"ambiguous");B.info.baseIntent.key=other;
  B.info.taskId=63;stop(7,0,"ambiguous");B.info.taskId=64;
  A.info.taskId=88;stop(7,0,"number");A.info.taskId=63;
  base.key=other;stop(7,0,"missing");base.key=key;
  base.cmp=new ComponentName(host,ProxyActivity.P1.class);stop(7,0,"proxy");base.cmp=cmp;
  base.flags=0x18080000;stop(7,0,"flags");
  base.flags=0x18882000;stop(7,0,"flags");base.flags=0x18082000;
  A.info.numActivities=1;stop(7,0,"active");A.info.numActivities=0;
  A.info.isRunning=true;stop(7,0,"active");A.info.isRunning=false;
  A.info.topActivity=cmp;stop(7,0,"active");A.info.topActivity=null;
  A.info.baseIntent=null;stop(7,0,"unknown");A.info.baseIntent=base;
  DualTrial.Check checked=trial.inspect(host,7,0);
  assert checked.getEntry()!=null:checked.getReason();
  assert "context".equals(trial.submit(host,7,0,checked,()->false));
  int[] times={0};
  assert "context".equals(trial.submit(host,7,0,checked,()->++times[0]==1));
  assert "changed".equals(trial.submit(host,7,1,checked,()->true));
  A.info.taskId=90;assert "number".equals(trial.submit(host,7,0,checked,()->true));A.info.taskId=63;
  pin.target.action+="old";assert "pin".equals(trial.submit(host,7,0,checked,()->true));pin.target.action=token;
  byte[] bad=baseline.clone();bad[12]^=1;Files.write(file,bad);stop(7,0,"baseline");
  Files.delete(file);stop(7,0,"baseline");
  events.clear();DualAudit.wrapper(base,false,true,true,true);DualAudit.shell(base,true);
  assert events.isEmpty();Files.write(file,baseline);
  assert am.moved.isEmpty();
  assert DualAudit.canDispatch(base,7,muse,true,true,true);
  assert !DualAudit.canDispatch(base,8,muse,true,true,false);
  assert !DualAudit.canDispatch(base,7,muse,false,true,true);
  assert !DualAudit.canDispatch(base,7,muse,true,false,true);
  assert !DualAudit.canDispatch(base,7,"other",true,true,true);
  assert DualAudit.canDispatch(new Intent(host,MainActivity.class),8,null,false,false,false);
  diagnosticMatrix(base,"A");
  diagnosticMatrix(B.info.baseIntent,"B");
  assert am.moved.isEmpty();
  assert Arrays.equals(baseline,Files.readAllBytes(file));
  System.out.println("PASS no move on missing, altered, reused or ambiguous task, wrong user, stale pin, active, lost focus, wrong boot or corrupt baseline");
  events.clear();A.fail=true;
  assert "exception".equals(trial.submit(host,7,0,checked,()->true));
  assert events.equals(List.of("slot=A event=trial_request","slot=A event=trial_exception"));
  assert A.calls==1 && am.moved.isEmpty();
  A.fail=false;events.clear();
  for(int i=0;i<2;i++){
   int start=am.moved.size();
   DualLab.INSTANCE.testRetained(host,7,i,()->true);
   for(int n=0;n<300 && events.size()<2*(i+1);n++)Thread.sleep(10);
   assert am.moved.size()==start+1 && am.moved.get(start)==63+i:events;
   assert events.get(2*i).equals("slot="+"AB".charAt(i)+" event=trial_request");
   assert events.get(2*i+1).equals("slot="+"AB".charAt(i)+" event=trial_returned");
   if(i==0)am.tasks.remove(A);
  }
  assert events.size()==4 && A.calls==2 && B.calls==1;
  assert Arrays.equals(baseline,Files.readAllBytes(file));
  assert Context.pins.requests==0 && Context.pins.updates==0;
  assert DualLedger.read(host,0).id.equals(icons[0].id);
  assert DualLedger.read(host,1).id.equals(icons[1].id);
  Path marker=host.getNoBackupFilesDir().toPath().resolve("user-7/.mt3-owner");
  Files.delete(marker);DualLedger.scope(7,true);stop(7,1,"owner");
  System.out.println("PASS exact A/B via manager, B independent after A removed, exception without retry, no implicit success, rebind or repin");
 }
}
'''
proxy_source=(core/"proxy/ProxyActivity.java").read_text()
probe="DualAudit.shell(getIntent(), savedInstanceState != null);"
assert proxy_source.count(probe)==1
assert probe in proxy_source.split("if (top.niunaijun.blackbox.DualAudit.retained(getIntent())) {",1)[1].split("}",1)[0]
trial_source=(app/"DualTrial.kt").read_text()
assert trial_source.count(".moveToFront()")==1
for forbidden in ("getExtras(", "Bundle", "startActivity", "updateShortcuts", "requestPinShortcut", "prepareDualTask", "DualRelay", "DualLedger.reserve", "DualAudit.save"):
    assert forbidden not in trial_source
assert "DualTrial" not in (app/"DualPins.kt").read_text()
assert (app/"DualReport.kt").read_text().count("DualLab.testRetained(")==1
# Use the actual daemon's target selection methods against a controlled Android process table.
manager=(core/"core/system/BProcessManagerService.java").read_text()
methods=manager[manager.index("    MuseProcesses.Target prepareMuse"):manager.index("    // Do not authorize a recovery")]
name="top.niunaijun.blackbox.core.system.BProcessManagerService"
stubs[name]=stubs[name].replace("// PRODUCTION",methods.replace("SpaceTrace.shortcuts()", "top.niunaijun.blackbox.SpaceTrace.shortcuts()").replace("Log.i(", "android.util.Log.i("))
stubs["top.niunaijun.blackbox.core.system.PushReceiver"]="class PushReceiver {static void sample(ProcessRecord p){} static void inspect(ProcessRecord p){}}"
with TemporaryDirectory() as tmp:
    t=Path(tmp)
    for name,src in stubs.items():
        parent,cls=name.rsplit(".",1)
        (t/(cls+".java")).write_text(f"package {parent}; public {src}")
    (t/"TrialTest.java").write_text(f"package {pkg};"+trial_test)
    (t/"AuditTest.java").write_text(f"package {pkg};"+audit_test)
    # Compile the real proxy rewrite with an Android launcher double.
    proxy=(current_core/"fake/service/IShortcutManagerProxy.java").read_text()
    method=proxy[proxy.index("    private static ShortcutInfo rewriteShortcutInfo"):proxy.index("    private static Object forwardPinShortcut")]
    (t/"Rewrite.java").write_text("package "+pkg+";"+"""
import android.content.*;
import android.content.pm.*;
import android.os.Build;
import android.graphics.drawable.Icon;
import top.niunaijun.blackbox.*;
import top.niunaijun.blackbox.app.BActivityThread;
class Rewrite {
 static class Slog {static void d(String t,String msg){}}
 static Icon extractPortableIcon(ShortcutInfo i,Context c){return null;}
 static ShortcutInfo run(ShortcutInfo info,boolean update){return rewriteShortcutInfo(info,update);}
""" +method+"}")
    (t/"PinTest.java").write_text(f"package {pkg};"+test)
    cp=os.pathsep.join(map(str,[t,compiled,jar("kotlin-stdlib"),jar("kotlinx-coroutines-core-jvm"),sdk]))
    # Separate guest class loader in DirectChecks shares the real file lock with
    # the manager JVM. Grant package access across loaders in the test copy only.
    (t/"DualLife.java").write_text((core/"DualLife.java").read_text().replace(
        "    static synchronized String hold()", "    public static synchronized String hold()").replace(
        "    static synchronized String current()", "    public static synchronized String current()"))
    subprocess.run(["javac","-proc:none","-d",t,"-classpath",cp,current_core/"GuestWatch.java",current_core/"ColdWindowService.java",current_core/"SpaceEntrance.java",current_core/"SpaceScroll.java",core/"SpacePin.java",core/"PinCapture.java",core/"DualWatch.java",core/"MarkKey.java",current_core/"ColdStartGate.java",core/"TabProbe.java",core/"DualRelay.java",core/"DualAudit.java",
                    core/"core/system/notification/NotificationChecks.java",core/"core/system/NotificationKeeper.java",
                    core/"DualPause.java",core/"core/system/DaemonService.java",root/"tests/PauseChecks.java",
                    core/"core/system/MuseProcesses.java",core/"core/system/KeepRecovery.java",root/"tests/OwnerChecks.java",
                    root/"tests/SourceChecks.java",root/"tests/GapChecks.java",root/"tests/StartupChecks.java",root/"tests/WindowChecks.java",root/"tests/PaceChecks.java",root/"tests/PermitChecks.java",root/"tests/RestartChecks.java",root/"tests/DirectChecks.java",root/"tests/TabChecks.java",root/"tests/ColdChecks.java",root/"tests/MarkChecks.java",app/"DualState.java",app/"DualBinding.java",app/"DualLedger.java",*t.glob("*.java")],check=True)
    seed=t/"permit-seed"
    def pace(mode):
        folder=t/("permit-"+mode)
        if mode=="seed": folder.mkdir()
        else: shutil.copytree(seed,folder)
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-Dmt38="+str(bool(baseline)).lower(),
                        "-cp",cp,pkg+".PermitChecks",mode],check=True)
    if os.environ.get("STARTUP_ONLY"):
        assert baseline, "PACE_MT36 required for real interrupted-state upgrade"
        pace("seed")
        pace("r26Direct")
        def trial(case,prior):
            old="mt36" if prior else "rc120"
            folder=t/(old+case)
            origin=t/"mt36Exact" if case.startswith("Review") else t/"permit-r26Direct"
            shutil.copytree(origin,folder)
            subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-Dmt36="+str(prior).lower(),
                            "-cp",cp,pkg+".PermitChecks","r26WinInitEmpty"+case],check=True)
        for case in ("Exact","OldBelow","OldEqual","OldAbove"):trial(case,True)
        updated=t/"updated";updated.mkdir()
        cp=os.pathsep.join([str(updated),cp.replace(str(compiled),str(current_compiled))])
        subprocess.run(["javac","-proc:none","-d",updated,"-classpath",cp,
                        current_core/"DualWatch.java",current_core/"ColdStartGate.java",current_core/"TabProbe.java"],check=True)
        cases=("Exact","ReviewAttached","ReviewEmpty","ReviewOther","ReviewCancel","ReviewAllow","OldBelow",
            "OldEqual","OldAbove","Below","Equal","Above","Slower","SlowScan","WalkExpiry","LateTags",
            "Kept","Switch","Blank","Permanent","NoFocus","Touch","Focus","Lock","Revoke","Service","Death",
            "LateCommit","Expired","Clock","NoDone","StuckAfter")
        from concurrent.futures import ThreadPoolExecutor
        selected=os.environ["CASES"].split(",") if os.environ.get("CASES") else cases
        with ThreadPoolExecutor(max_workers=2) as pool:
            list(pool.map(lambda case:trial(case,False),selected))
        raise SystemExit(0)
    def pace_trials():
        return ("ready","middle","anchor","late","last","never","kept","slowEffect",
                 "drop2","drop5","after5","manual","touchBefore","touchAfter","blur","wrong","flicker",
                 "partial","source","lateFocus","token","noEffect","regress","lateCommit","drift",
                 "noFrame","staleFrame","earlyTouch","preCommit","lateBlur","dropAtFive")
    window_cases=("raceFrame","raceTimer","raceTouch","raceBlur","raceDetach","raceRoot","raceTask",
        "traceOne","traceTwo","barrierTouch","barrierFocus","barrierRevoke","deriveSlow","deriveReject","deriveFocus","deriveTouch",
        "deriveLoss","deriveMissing","deriveRevoked","beforeAttach","death5","death850","death1100",
        "death1300","death3000","death5200","death7050","blank","partial","rollback","latePage",
        "delayed","slowLink","denied","silent","wrongLink","disconnect","repeat","lock","focus",
        "touch","changed","revoke","switched","lostReply","late","tamper","write1","write2",
        "write3","write1Tamper","write2Peer","write3Revoke","stalledAction","stalledQueue","stalledSample")
    gap_cases=tuple("Gap"+name for name in (
        "foldOne","foldTwo","pageOnly","empty","single","selected","partialPage","late","atCheck",
        "afterCheck","stuck","stuckPage","stuckEmpty","stuckPlain","unknown","wrong","reorder",
        "pageOrder","disabled","role","conflict","duplicate","ambiguous","source","pageSource","unsafePage",
        "laterLost","tentativeLost","lateRollback","postMissing","latePartial","before","false","throw",
        "focus","touch","window","disconnect","manager","revoked","switch","lock","repeated",
        "lostAck","wrongAck","slowAck","badProof","skip","lateQueue","beforePartial","keptPartial","slowNoGap","idleGap"))
    if os.environ.get("WINDOW_ONLY") or os.environ.get("GAP_ONLY"):
        pace("seed")
        pace("r26Direct")
        from concurrent.futures import ThreadPoolExecutor
        def window(case):
            dest=t/("permit-r26Win"+case)
            shutil.copytree(t/"permit-r26Direct",dest)
            return subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-Dmt38="+str(bool(baseline)).lower(),
                        "-cp",cp,pkg+".PermitChecks","r26Win"+case],capture_output=True,text=True)
        with ThreadPoolExecutor(max_workers=3) as pool:
            selected=gap_cases if os.environ.get("GAP_ONLY") else window_cases
            if baseline: selected=selected[:2]
            if os.environ.get("CASES"):selected=os.environ["CASES"].split(",")
            results=list(pool.map(window,selected))
            for case,r in zip(selected,results):
                print(r.stdout.strip() if not r.returncode else "FAIL "+case+" "+r.stdout+r.stderr,flush=True)
            assert not any(r.returncode for r in results)
        raise SystemExit(0)
    def delayed_provider(version):
        folder=t/("overlap-"+version)
        shutil.copytree(t/"permit-r26Direct",folder)
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-Dmt38="+str(version=="mt38").lower(),
                        "-cp",cp,pkg+".PermitChecks","r26DirectOverlapEmpty-B"],check=True)
    def hot_only(version):
        folder=t/("hot-"+version)
        folder.mkdir()
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-Dmt38="+str(version=="mt38").lower(),
                        "-cp",cp,pkg+".PermitChecks","hotOnly"],check=True)
    if os.environ.get("SOURCE_ONLY"):
        assert not baseline
        def run_source(dest,mode,clazz="PermitChecks",alias=False):
            subprocess.run(["java","-ea","-Drelease.gate=true","-Dnative.source=true","-Dnative.alias="+str(alias).lower(),
               "-Dprofiles="+str(mode in ("twoProfiles","lostProfile") or mode.startswith("growth")).lower(),"-Dtest.dir="+str(dest),"-cp",cp,pkg+"."+clazz,mode],check=True)
        aliases_folder=t/"aliases";aliases_folder.mkdir()
        for case in ("historyAliases","historyReadAliases"):
            run_source(aliases_folder,case,"SourceChecks")
        times_folder=t/"timings";times_folder.mkdir()
        for case in ("historyTimings","historyTimingsRead"):
            run_source(times_folder,case,"SourceChecks")
        log_folder=t/"history";log_folder.mkdir()
        for mode in ("historySeed","historyRead","historyExpired","historyCorrupt"):
            run_source(log_folder,mode,"SourceChecks")
        for case in ("Recover","Repeat","Reject","Destroy","Replace","Starting","Dead","Root","Stack",
                     "Key","Revoke","Race","Life","Reset"):
            folder=t/("idle"+case);folder.mkdir()
            run_source(folder,"singleIdle"+case,"SourceChecks")
        for case in ("Local","Relay","Single","Other","Revoke","Input"):
            folder=t/("tracked"+case);folder.mkdir()
            run_source(folder,"rejoinFlipTracked"+case,"SourceChecks")
        for mode in ("singleLabForeignRobotRedraw","singleLabForeignRobotPageChange","singleEdgeRepeat","singleEdgeTap","singleEdgeReverse","singleEdgeDrift","singleEdgeAxis","singleEdgeScroll","singleLabForeignRobot","singleLabOnFocusForeignRobot","singleLabForeignRobotDelayed","singleLabForeignRobotBlur","singleLabForeignRobotExpiry",'singleLabOnFocusLateChat','singleLabOnFocusLate','singleLabOnFocusForeignChat','singleLabOnFocusLateInputChat','singleLabNormalChat','singleLabEarlyChat','singleLabLateChat','singleLabNormal','singleLabEarly','singleLabLate','singleLabLateInputChat','singleLabLateFocusLossChat','singleLabForeignChat',
                     "singleScroll","singleSeed","singleGuestDeath","singleKept","singleManual","singleWrong","singleOther","singlePartial","singleGrew","twoProfiles","lostProfile","repin","emptyReset","limits"):
            folder=t/mode;folder.mkdir()
            run_source(folder,mode,"SourceChecks")
            if mode=="singleSeed":
                for fail in ("Layout","Refused","HandoffClean","HandoffLost","HandoffWarm","HandoffLive",
                             "HandoffTag","HandoffDocument","HandoffEndpoint","HandoffLife","HandoffBoot","HandoffRevoke"):
                    copy=t/("first"+fail)
                    shutil.copytree(folder,copy)
                    run_source(copy,"singleBoot"+fail,"SourceChecks")
                run_source(folder,"singleBootDeath","SourceChecks")
                run_source(folder,"singleBoot","SourceChecks")
        for case in ("rejoinFirst","rejoinSelected","rejoinSaved","rejoinInput",
                     "rejoinRevoke","rejoinLate","rejoinMismatch","rejoinOther",
                     "rejoinDecline","rejoinStale","rejoinChanged","rejoinChangedAgain","rejoinReorder",
                     "rejoinFlipParked","rejoinCardFinishReappear","rejoinFlipLocal",
                     "rejoinFlipSingle",
                     "rejoinFlipRelay",
                     "rejoinFlipInput",
                     "rejoinFlipOther",
                     "rejoinFlipRevoke",
                     "rejoinFlipAgain",
                     "rejoinFlipChanged",
                     "rejoinCardBriefLocal",
                     "rejoinCardBriefStack",
                     "rejoinCardFinish",
                     "rejoinCardFinishRevoke",
                     "rejoinCardFinishReuse",
                     "rejoinCardLost",
                     "rejoinCardMissing",
                     "rejoinCardStack"):
            folder=t/case; folder.mkdir()
            run_source(folder,case,"SourceChecks")
            if case in ("rejoinFirst","rejoinSelected","rejoinSaved"):
                # Read the newly persisted record in another JVM after a simulated boot.
                run_source(folder,"singleBoot","SourceChecks")
        for case in ("growthClean","growthRemoval","growthOrders","growthSeed"):
            folder=t/case; folder.mkdir()
            run_source(folder,case,"SourceChecks")
            if case=="growthSeed":
                run_source(folder,"growthBoot","SourceChecks")
        for first in ("firstNormal","firstKept","firstTakeover","firstRevoke","firstMissing","firstRetry","firstRetryInput","captureLimits","firstSeed"):
            dest=t/first;dest.mkdir()
            run_source(dest,first,"SourceChecks")
            if first=="firstSeed":
                run_source(dest,"firstBoot","SourceChecks")
        options=t/"options";options.mkdir()
        run_source(options,"options","SourceChecks")
        extra_seed=t/"extra";extra_seed.mkdir()
        run_source(extra_seed,"extraSeed","SourceChecks")
        for case in ("Early","Intent","EarlyIntent","EarlyIntentStack","EarlyIntentRace","EarlyIntentRevoke",
                     "EarlyIntentKey","EarlyIntentLife","EarlyIntentDead","EarlyIntentRetry"):
            dst=t/("repeat"+case)
            shutil.copytree(extra_seed,dst)
            run_source(dst,"extraRepeat"+case,"SourceChecks")
        for case in ("Chat","Selected","Race","Revoke","Life","Stack","Boot","Old","Foreign","RelayChat","RelayLife"):
            dst=t/("exitTracked"+case)
            shutil.copytree(extra_seed,dst)
            run_source(dst,"extraExitTracked"+case,"SourceChecks")
        # End of interrupted document regressions.
        import shutil
        for case in ("DoorTraceParkReplaceRedraw","DoorTraceParkReplace","DoorTraceParkReplaceChat","DoorTraceParkReplacePause","DoorTraceParkReplaceToken","DoorTraceParkReplaceDrift","DoorTraceHomeReplace","DoorTraceParkLate","DoorTraceParkChatLate","WaitSame","WaitDrop","WaitAll","WaitNormal","WaitInvalid","WaitActive","ChatDelayed","ChatLeading","ChatGrow","ChatGrowReorder","ChatReorder","ChatConflict","ChatInput","ChatRevoke","ChatMissing","ChatControls",
                     "LateReady","LateCommit","Mixed4600","Mixed8500","Mixed14500","Mixed18500",
                     "BeginCold","BeginSlow","BeginExpired","BeginInput","BeginFocus","BeginWindow","BeginTask","BeginGrant","BeginScan","BeginNoAck","BeginBadAck","BeginStop","BeginSupersede",
                     "AttachWrap","AttachReplace","AttachLate","AttachChanged","AttachToken","AttachDecor","AttachNull","AttachInput","AttachFocus","AttachPause","AttachTimeout","AttachDeadline","AttachSupersede","AttachGrant","AttachBack",
                     "CheckWrap","CheckFour","CheckFive","CheckUnrelated","CheckSubclass","CheckInput","CheckFocus","CheckBack","CheckToken","CheckRoot","CheckId","CheckIdKnown","CheckIdAfter","CheckIdSwap","CheckIdPartial","CheckIdToken","CheckIdFullLate","CheckIdFullKept","CheckIdFullRole","CheckIdFullGrowth","CheckIdFullOrder","CheckIdFullMixed","CheckIdFullToken","CheckIdFullTouch","CheckIdFullFocus","CheckIdFullRepeat","CheckIdLost","CheckIdPartialSlow","CheckIdPartialRemoved","CheckDenied","CheckEndpoint","CheckLost","CheckDetach","CheckRefresh","CheckTimeout","CheckQuery",
                     "DoorTraceTouchChat","DoorTraceTouchChatIntact","DoorTraceHomeChat","DoorTraceTouch","DoorTracePark","DoorTraceHome","DoorScroll","DoorScrollDrift","DoorHorizontal","DoorTiny","DoorLong","DoorMulti",
                     "DoorFastWrapped","DoorBack","DoorFast200","DoorFast500","DoorFast1000","DoorFastTap","DoorFastToken","DoorFastOrder","DoorFastForeign","DoorFastChange","DoorFastFocus","DoorFastRepeat","DoorWarm","DoorTap","DoorLost","DoorDrift","DoorRefused","DoorTimeout","DoorEarly","DoorStay","DoorStayBoot","DoorStayInput","DoorStayRevoked","DoorStayTap","DoorStayDrift","DoorStayHome","BootIdle","BootIdleLost","BootIdleLate","DoorPause","DoorWindow","Same","QuickHome","ExitHostSame","ExitHostRebuild","ExitHostLate","ExitHostLateSame","ExitHostStopped","ExitHostLateRotate","ExitHostRotate","ExitHostReused","ExitHostPresent","ExitHostRevoked","ExitHostWrongBinder","ExitHostChangedBoot","ExitHostBothGone","ExitHostForget","ExitRemoved","ExitRemovedKnown","ExitRemovedPresent","ExitRecreate","ExitStranger","ExitMissingLive","DoorFastDelegate","DoorFastSwapped","DoorFastDelegateInput","ExitDetached","Exit","ExitWarm","ExitStay","ExitLost","ExitStill","ExitReuse","ExitRevoked","ExitRace","ExitInput","BootReverse","BootSlow","BootLoading","BootLoadingSelected","BootLoadingSelectedOther","BootLoadingSelectedRevoke","BootLoadingSelectedRollback","BootLoadingChanged","BootPace","BootLink","BootLinkLost","BootPartial","BootFrame","BootGap","BootFlags","BootReorder","BootExpired","BootRetry","BootRetryLate","BootRetryRevoke","Kept","Wrong","Missing","Duplicate","Drift","Revoke","Corrupt","Pin","Swap","Conflict","LostLock"):
            dst=t/("extra-"+case)
            shutil.copytree(extra_seed,dst)
            run_source(dst,"extra"+case,"SourceChecks")
            if case=="BootReverse":
                run_source(dst,"extraBootAgain","SourceChecks")
        multiple=t/"multiple";multiple.mkdir()
        run_source(multiple,"multiple","SourceChecks")
        repair=t/"repair";repair.mkdir()
        run_source(repair,"repair","SourceChecks")
        if os.environ.get("REPAIR_ONLY"):
            raise SystemExit(0)
        sample=t/"source";sample.mkdir()
        run_source(sample,"source","SourceChecks")
        ui=t/"ui";ui.mkdir()
        run_source(ui,"setup","SourceChecks")
        legacy=t/"legacy";legacy.mkdir()
        run_source(legacy,"legacy","SourceChecks")
        seed.mkdir()
        run_source(seed,"seed")
        for case in ["AB","BA","beforeUnlock","missingKey","managerAgain","peerNoRelay","revoke","scope","staleRelay"]:
            dest=t/("same-boot-"+case)
            shutil.copytree(seed,dest)
            run_source(dest,case)
        grant=t/"stage"
        shutil.copytree(seed,grant)
        run_source(grant,"r26Direct")
        for case in ["-AB","-BA","Relay-AB","Relay-BA"]:
            dest=t/("native"+case)
            shutil.copytree(grant,dest)
            run_source(dest,"r26DirectEmpty"+case)
        for change in ("Revoke","Boot","Pin","Peer","Lock","Card","Uninstall","Action","Removed","Query","User"):
            dest=t/("native-entry-"+change)
            shutil.copytree(grant,dest)
            run_source(dest,"r26DirectEntryEmpty"+change)
        # One alias and one primary, each tested as first and second cold entry.
        other=t/"alias-seed";other.mkdir()
        run_source(other,"seed",alias=True)
        run_source(other,"r26Direct",alias=True)
        for case in ["-AB","Relay-BA"]:
            dest=t/("alias"+case)
            shutil.copytree(other,dest)
            run_source(dest,"r26DirectEmpty"+case,alias=True)
        raise SystemExit(0)
    if os.environ.get("RC_ONLY"):
        assert not baseline
        def run_rc(dest,case):
            subprocess.run(["java","-ea","-Drelease.gate=true","-Dtest.dir="+str(dest),"-cp",cp,
                            pkg+".PermitChecks",case],check=True)
        seed.mkdir()
        run_rc(seed,"seed")
        original=t/"permit-r26Direct"
        shutil.copytree(seed,original)
        run_rc(original,"r26Direct")
        for case in ["r26DirectEmpty"+order for order in ("-AB","-BA","Relay-AB","Relay-BA","RelayBusy-BA","RelayBusyFixed-BA")] + [
                    "r26DirectEntryEmpty"+fault for fault in ("Revoke","Boot","Pin","Peer","Lock","Card","Uninstall","Action")]:
            dest=t/("release-"+case)
            shutil.copytree(original,dest)
            run_rc(dest,case)
        raise SystemExit(0)
    if os.environ.get("ENTRY_ONLY"):
        assert not baseline
        pace("seed")
        pace("r26Direct")
        for kind in ("Revoke","Boot","Pin","Peer","Lock","Card","Uninstall","Action"):
            dest=t/("entry-"+kind)
            shutil.copytree(t/"permit-r26Direct",dest)
            subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-cp",cp,
                            pkg+".PermitChecks","r26DirectEntryEmpty"+kind],check=True)
        raise SystemExit(0)
    if os.environ.get("FOLD37_ONLY"):
        assert baseline,"Supply PACE_MT37 with mt37 sources and debug Kotlin classes"
        pace("seed")
        pace("r26Direct")
        for prior in (True,False):
            if not prior:
                updated=t/"updated"
                updated.mkdir()
                cp=os.pathsep.join([str(updated),cp.replace(str(compiled),str(current_compiled))])
                subprocess.run(["javac","-proc:none","-d",updated,"-classpath",cp,
                                current_core/"DualWatch.java",current_core/"ColdStartGate.java",current_core/"TabProbe.java"],check=True)
            dest=t/("fold-"+str(prior))
            shutil.copytree(t/"permit-r26Direct",dest)
            subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-Dmt37="+str(prior).lower(),
                            "-cp",cp,pkg+".PermitChecks","r26DirectEmptyRelayFold37-BA"],check=True)
        raise SystemExit(0)
    if baseline or os.environ.get("PACE_ONLY"):
        pace("seed")
        for case in pace_trials(): pace("pace"+case)
        if baseline:
            # Reuse the exact mt38 simulated launcher, marker, authorization and
            # signed plan files. No mt25 grant, matching the reported handset.
            pace("r26Direct")
            hot_only("mt38")
            delayed_provider("mt38")
            for order in ("RelayBusy-BA","RelayBusy-AB","RelayBusyFixed-BA","Relay-BA","Relay-AB","RelayControl-BA","RelayFull-BA","AB","BA"):
                case="r26DirectEmpty"+(order if "-" in order else "-"+order)
                dest=t/("old-"+case)
                shutil.copytree(t/"permit-r26Direct",dest)
                subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-Dmt38=true","-cp",cp,
                                pkg+".PermitChecks",case],check=True)
            # Create the exact one-renewed state using mt38 compiled code.
            half=t/"mt38-B-only"
            shutil.copytree(t/"permit-r26Direct",half)
            subprocess.run(["java","-ea","-Dtest.dir="+str(half),"-Dmt38=true","-cp",cp,
                            pkg+".PermitChecks","r26DirectHalfEmpty-B"],check=True)
            updated=t/"updated"
            updated.mkdir()
            cp=os.pathsep.join([str(updated),cp.replace(str(compiled),str(current_compiled))])
            subprocess.run(["javac","-proc:none","-d",updated,"-classpath",cp,
                            current_core/"DualWatch.java",current_core/"ColdStartGate.java",current_core/"TabProbe.java"],check=True)
            hot_only("rc120")
            delayed_provider("rc120")
            for order in ("AB","BA"):
                case="r26DirectEmptyMixed-"+order
                dest=t/case
                shutil.copytree(half,dest)
                subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-cp",cp,
                                pkg+".PermitChecks",case],check=True)
                print("PASS mt38 B-only -> rc120 next boot, original pins and six empty cards",order)
            for order in ("RelayBusy-BA","RelayBusy-AB","RelayBusyFixed-BA","Relay-BA","Relay-AB","RelayControl-BA","RelayFull-BA","AB","BA","Gap-AB","Gap-BA"):
                case="r26DirectEmpty"+(order if "-" in order else "-"+order)
                dest=t/case
                shutil.copytree(t/"permit-r26Direct",dest)
                subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-cp",cp,
                                pkg+".PermitChecks",case],check=True)
                print("PASS mt38 -> rc120 direct restart, six extra empty cards",order)
        raise SystemExit(0)
    hot_only("rc120")
    limits = (
        'limitSeed', 'limit-A', 'limit-B', 'limit-AB', 'limit-BA',
        'limitAgain-BA', 'limitPost', 'limitDialog', 'limitSingle', 'limitRunning',
        'limitTop', 'limitVisible', 'limitBase', 'limitRoute', 'limitSelector',
        'limitTarget', 'limitProxy', 'limitProxySwap', 'limitFlags', 'limitFake',
        'limitSwap', 'limitReuse', 'limitDuplicate', 'limitThird', 'limitRead',
        'limitMissing', 'limitNoTarget', 'limitCorrupt', 'limitOff', 'limitBoot',
        'limitScope', 'limitPin', 'limitProof', 'limitCollision', 'limitLate',
        'limitLateOff', 'limitScan', 'limitEmpty-AB', 'limitEmpty-BA', 'limitTransition',
        'limitPeerDrift', 'limitLockDrift', 'limitSplit', 'limitTruncated', 'limitAlias', 'limitUnmarked',
    )
    for mode in ("seed",*limits,"cardsA","cardsB","cardsMixed","cardsEmpty","cardsLegacy","cardsLate",
                 "cardsUnreadable","cardsDuplicate","cardsNumber","cardsIdentity","cardsNoSeal","cardsPeer",
                 "cardsFocus","cardsOrdinary","same-A","same-B","same-AB","same-BA","boot-A","boot-B","boot-AB","boot-BA",
                 "sameAgain-BA","bootAgain-BA","third","invalidMac","bootEmpty-AB","bootAbsent-BA","sameEmpty-B","sameAbsent-A","managerAgain","manager",
                 "guest","peerNoRelay","staleRelay","late","noService","locked","beforeUnlock","missingKey",
                 "corrupt","wrongBoot","tamper","missingLock","revoke","forget","scope","icon","redirect",
                 "task","peer","reuse","duplicate","bootRunning","repeat","interrupted","kept","revoked",
                 "focus","touch","badPeer","changed","post"):
        folder=t/("permit-"+mode)
        if mode in ("seed","manager","guest"):
            folder.mkdir()
        else:
            source=t/("permit-"+mode.split("Again-")[0]+"-AB") if "Again-" in mode else seed
            if mode in limits and mode not in ("limitSeed","limitDialog") and "Again-" not in mode:
                source=t/("permit-limit-A" if mode=="limitSplit" else "permit-limitSeed")
            shutil.copytree(source,folder)
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-cp",cp,pkg+".PermitChecks",mode],check=True)
        if mode=="seed":
            for case in pace_trials(): pace("pace"+case)
        if mode=="limitSeed":
            # Independent JVMs. Each trial starts from a private copy of the
            # signed seed or one of the previous, fully completed generations.
            from concurrent.futures import ThreadPoolExecutor
            def restart(case):
                origin="r26Enroll"
                if case in ("r26Enroll","r26Dialog","r26Unarmed"): origin="limitSeed"
                elif case.startswith("r26NextHalf"): origin="r26-A"
                elif case.startswith("r26NextLess"): origin="r26Less-AB"
                elif case.startswith("r26Next"): origin="r26-AB"
                dest=t/("permit-"+case)
                shutil.copytree(t/("permit-"+origin),dest)
                subprocess.run(["java","-ea","-Dtest.dir="+str(dest),"-cp",cp,pkg+".PermitChecks",case],check=True)
            restart("r26Enroll")
            trials=(
                'r26-A', 'r26-B', 'r26-AB', 'r26-BA',
                'r26GateValid','r26GateFake','r26GateLock','r26GateRevoke','r26GateBinder',
                'r26GatePin','r26GateConflict','r26GateInstance','r26GateAction',
                'r26PairBoth','r26PairService','r26PairRevoke','r26PairPin','r26PairExtra','r26PairLock','r26PairLost',
                'r26Fourth','r26Join-A','r26WaitRetry-A',
                'r26Empty-AB', 'r26Empty-BA', 'r26Absent-AB', 'r26Absent-BA',
                'r26Less-AB', 'r26None-BA', 'r26Before-A', 'r26Dialog',
                'r26Late-A', 'r26Arrival-BA', 'r26Unarmed', 'r26Revoke',
                'r26Corrupt', 'r26Short', 'r26NoKey', 'r26NoPlan',
                'r26NoPin', 'r26NoLock', 'r26Locked', 'r26Unlock',
                'r26NoService', 'r26Running', 'r26PeerTop', 'r26Number',
                'r26AbsentReuse', 'r26Single', 'r26Active', 'r26Identity',
                'r26Unknown', 'r26NoneReuse', 'r26NextLessReturn', 'r26Read',
                'r26Drift', 'r26Switch', 'r26LateOff', 'r26LateChange',
                'r26NoneCollision', 'r26NextRollback', 'r26Scope', 'r26NextHalf-BA',
                'r26Next-AB', 'r26NextLess-BA',
                'r26Repeat-A', 'r26Focus', 'r26PostFocus', 'r26PostMark',
                'r26FastRelay1','r26FastRelay2','r26FastRelay3','r26FastRelay4','r26FastRelay5',
                'r26FastRelay6','r26FastRelayNegative','r26FastRelayPin','r26FastRelayRevoke',
                'r26FastRelayService','r26FastRelayCard','r26FastRelayLock','r26FastRelayActive',
                'r26FastNotRunning','r26FastWrongNumber','r26FastWrongProxy','r26FastTwoPages',
                'r26FastService','r26FastDuring','r26FastCard','r26FastUnknown','r26FastDrop',
                'r26FastPin','r26FastRevoked','r26FastLock','r26FastMissing','r26FastSwap',
                'r26FastPeer','r26FastPeerService','r26FastNegative','r26FastPing','r26FastReclaim',
            )
            with ThreadPoolExecutor(max_workers=3) as pool:
                trials+=tuple("r26Win"+case for case in window_cases+gap_cases)
                for stage in (False,True):
                    list(pool.map(restart,[case for case in trials if case.startswith("r26Next")==stage]))
    for mode in ("A","B","AB","BA","badDone","wrongCommit","multi","duplicate","expired","negative","dead","kept","repeat","timeout","live","held","conflict","peer","boot",
                 "revokeBefore","touch","focus","pause","window","order","drift","revoke","pin","ref",
                 "wrong","extra","missing","collision","resource","refresh","actionError","actionFalse",
                 "tamper","delay","post","touchAfter","afterChange"):
        folder=t/("direct-"+mode)
        folder.mkdir()
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-cp",cp,pkg+".DirectChecks",mode],check=True)
    page=t/"page"
    page.mkdir()
    subprocess.run(["java","-ea","-Dtest.dir="+str(page),"-cp",cp,pkg+".MarkChecks","page"],check=True)
    marks=t/"marks"
    marks.mkdir()
    for mode in ("seed","restart","boot"):
        subprocess.run(["java","-ea","-Dtest.dir="+str(marks),"-cp",cp,pkg+".MarkChecks",mode],check=True)
    subprocess.run(["java","-ea","-Dtest.dir="+str(t),"-cp",cp,pkg+".PinTest"],check=True)
    tabs=t/"tabs"
    tabs.mkdir()
    subprocess.run(["java","-ea","-Dtest.dir="+str(tabs),"-cp",cp,pkg+".TabChecks"],check=True)
    for mode in ("same","reboot","absent","manager","legacy","reject","races","corrupt","live","lost","cancel","tagged"):
        folder=t/("cold-"+mode)
        folder.mkdir()
        subprocess.run(["java","-ea","-Dtest.dir="+str(folder),"-cp",cp,pkg+".ColdChecks",mode],check=True)
    reboot=t/"restart"
    reboot.mkdir()
    for mode in ("save","repair"):
        subprocess.run(["java","-ea","-Dtest.dir="+str(reboot),"-cp",cp,pkg+".PinTest",mode],check=True)
    manager=t/"manager"
    manager.mkdir()
    subprocess.run(["java","-ea","-Dtest.dir="+str(manager),"-cp",cp,pkg+".PinTest","manager"],check=True)
    audit=t/"audit"
    audit.mkdir()
    for mode in ("seed","restart","reboot"):
        subprocess.run(["java","-ea","-Dtest.dir="+str(audit),"-cp",cp,pkg+".AuditTest",mode],check=True)

    trial=t/"trial"
    trial.mkdir()
    seed_cp=cp
    # Optionally seed with the actual mt6 or mt7 source from its clean applied patch.
    previous=os.environ.get("MT7_ROOT") or os.environ.get("MT6_ROOT")
    if previous:
        old=Path(previous)/core.relative_to(root)
        legacy=t/"legacy"
        legacy.mkdir()
        subprocess.run(["javac","-proc:none","-d",legacy,"-classpath",cp,old/"DualAudit.java",
                        old/"DualWatch.java",*old.glob("TabProbe.java"),
                        Path(previous)/app.relative_to(root)/"DualLedger.java"],check=True)
        seed_cp=str(legacy)+os.pathsep+cp
        print("Using prior ledger, audit and watcher for baseline creation",flush=True)
    for mode,classpath in (("seed",seed_cp),("postboot",cp)):
        subprocess.run(["java","-ea","-Dtest.dir="+str(trial),"-cp",classpath,pkg+".TrialTest",mode],check=True)
