"""Host smoke test: compile real stack classes, replace Binder/Android with recording doubles."""
from pathlib import Path
import subprocess, tempfile, shutil, os

root = Path(__file__).resolve().parents[1]
base = 'top.niunaijun.blackbox'
src = root / 'Bcore/src/main/java' / base.replace('.', '/')
tmp = tempfile.TemporaryDirectory()
out = Path(tmp.name)

def stub(name, body):
    package, cls = name.rsplit('.', 1)
    path = out / (cls + '.java')
    path.write_text(f'package {package}; import android.content.*; import android.content.pm.*; '
                    f'import android.os.*; import {base}.core.system.*; public ' + body)

previous=os.environ.get('PACE_MT36')
if previous:src=Path(previous)/'Bcore/src/main/java'/base.replace('.', '/')
for cls in ['ActivityStack', 'ActivityRecord', 'TaskRecord']:
    shutil.copy(src / 'core/system/am' / (cls + '.java'), out)
shutil.copy(src / 'utils/ComponentUtils.java', out)
for name in ['android.os.Bundle', 'android.os.Looper', 'android.os.Message', 'android.os.Handler',
             'android.os.Binder', 'android.app.ActivityManager', 'android.content.Context',
             'android.content.pm.ComponentInfo', 'android.content.pm.ActivityInfo',
             'android.content.pm.ProviderInfo', 'android.content.pm.ResolveInfo',
             'android.content.pm.PackageManager', 'android.content.res.Resources',
             'android.content.res.TypedArray', 'android.util.Log', 'android.content.Intent',
             'black.android.app.BRActivityManagerNative', 'black.android.app.BRIActivityManager',
             'black.com.android.internal.BRRstyleable'] + [base+'.'+n for n in [
             'BlackBoxCore','utils.Slog','utils.compat.ActivityManagerCompat','app.BActivityThread',
             'core.system.BProcessManagerService','core.system.ProcessRecord',
             'core.system.pm.BPackageManagerService','core.system.pm.PackageManagerCompat',
             'proxy.ProxyActivity','proxy.ProxyManifest','proxy.record.ProxyActivityRecord']]:
    cls = name.split('.')[-1]
    body = {
    'Looper':'public static Looper getMainLooper(){return null;}',
    'Message':'public Object obj; public int what; public static Message obtain(Object... a){return null;}',
    'Handler':'''public Handler(Looper l){} public void handleMessage(Message m){}
        public void removeMessages(Object... a){} public void sendMessageDelayed(Message m,int t){}''',
    'Binder':'public static int getCallingPid(){return 1;}',
    'ActivityManager':'''public static class RecentTaskInfo {public int id; RecentTaskInfo(int i){id=i;}}
        public static int reads;public java.util.List<RecentTaskInfo> getRecentTasks(int a,int b){reads++;return java.util.List.of(new RecentTaskInfo(2),new RecentTaskInfo(1));}
        public void moveTaskToFront(int id,int flags){}''',
    'Context':'''public static String ACTIVITY_SERVICE=""; public Object getSystemService(String s){return new android.app.ActivityManager();}
        public void startActivity(Intent i){Intent.started=i;}''',
    'ComponentInfo':'public String packageName="guest",name,processName;',
    'ActivityInfo':'''public int theme,launchMode; public String taskAffinity="guest";
        public ActivityInfo applicationInfo=this;
        public static final int LAUNCH_MULTIPLE=0,LAUNCH_SINGLE_TOP=1,LAUNCH_SINGLE_TASK=2,LAUNCH_SINGLE_INSTANCE=3;''',
    'ProviderInfo':'public String authority;',
    'ResolveInfo':'public ActivityInfo activityInfo;',
    'PackageManager':'public static final int GET_ACTIVITIES=1;',
    'Resources':'''public Resources newTheme(){return this;}
        public TypedArray obtainStyledAttributes(int i,Object o){return new TypedArray();}''',
    'TypedArray':'public boolean getBoolean(int i,boolean b){return ProcessRecord.transparent;} public void recycle(){}',
    'Log':'public static void d(String a,String b){} public static void i(String t,String m){if(t.equals("MuseDualResume")){assert m.equals("event=claimed_root");return;}assert t.equals("MuseDualStart") && m.matches("event=(theme_done|process_ready|proxy_ready) ms=[0-9]+");}',
    'Slog':'public static void d(String a,String b){} public static void w(String a,String b){}',
    'Intent':'''public static final int FLAG_ACTIVITY_SINGLE_TOP=0x20000000,FLAG_ACTIVITY_NEW_TASK=0x10000000,
        FLAG_ACTIVITY_CLEAR_TOP=0x04000000,FLAG_ACTIVITY_CLEAR_TASK=0x8000,FLAG_ACTIVITY_MULTIPLE_TASK=0x08000000,
        FLAG_ACTIVITY_NEW_DOCUMENT=0x80000;
        public static final String ACTION_VIEW="VIEW"; public static Intent started;
        public Intent target; public Object record; public int user,flags; public String data,action,extra;
        public ComponentName component; public ComponentName getComponent(){return component;}
        public void setComponent(ComponentName c){component=c;} public int getFlags(){return flags;}
        public void addFlags(int f){flags|=f;} public void setAction(String a){action=a;}
        public String getAction(){return action;} public String getData(){return data;}
        public String getType(){return null;} public String getPackage(){return "guest";}
        public Object getCategories(){return null;}''',
    'BRActivityManagerNative':'public static BRActivityManagerNative get(){return new BRActivityManagerNative();} public Object getDefault(){return null;}',
    'BRIActivityManager':'''public static BRIActivityManager get(Object o){return new BRIActivityManager();}
        public void startActivity(Object... a){Intent.started=(Intent)a[2];}''',
    'BRRstyleable':'public static BRRstyleable get(){return new BRRstyleable();} public int Window(){return 0;} public int Window_windowIsTranslucent(){return 0;}',
    'BlackBoxCore':'public static Context getContext(){return new Context();} public static String getHostPkg(){return "host";} public static String getAppPackageName(){return "guest";}',
    'ActivityManagerCompat':'public static final int START_FLAG_DEBUG=2,START_FLAG_NATIVE_DEBUGGING=8,START_FLAG_TRACK_ALLOCATION=4;',
    'BProcessManagerService':'public static BProcessManagerService get(){return new BProcessManagerService();} public ProcessRecord startProcessLocked(Object... a){ProcessRecord.run(false);return ProcessRecord.fail?null:new ProcessRecord();}',
    'ProcessRecord':'''public int bpid; public IInterface appThread; public ProcessRecord bActivityThread=this;
        public static volatile boolean measure,fail,transparent,broken;
        public static final java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(2);
        public static volatile long processEnd,themeStart;
        public static final Thread caller=Thread.currentThread();
        public static void run(boolean theme){
            if(!measure)return;
            if(!theme)assert Thread.currentThread()==caller;
            try {
                if(theme)themeStart=System.nanoTime();
                if(!Boolean.getBoolean("previous")){
                    start.countDown();
                    if(!start.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("serial wait");
                }
                Thread.sleep(theme?70:160);
                if(!theme)processEnd=System.nanoTime();
            } catch(InterruptedException e){throw new AssertionError(e);}
        }
        public static java.util.List<Object> events=new java.util.ArrayList<>();
        public void handleNewIntent(IBinder t,Intent i)throws RemoteException{events.add(t);events.add(i);}
        public void finishActivity(IBinder t)throws RemoteException{events.add(t);}''',
    'BPackageManagerService':'''public static BPackageManagerService get(){return new BPackageManagerService();}
        public ResolveInfo resolveActivity(Intent i,int f,String t,int u){ResolveInfo r=new ResolveInfo();
        r.activityInfo=new ActivityInfo();r.activityInfo.name=i.component.name();
        if ("SpaceHandler".equals(r.activityInfo.name)) r.activityInfo.launchMode=ActivityInfo.LAUNCH_SINGLE_INSTANCE;
        if ("SpaceMain".equals(r.activityInfo.name)) r.activityInfo.launchMode=ActivityInfo.LAUNCH_SINGLE_TOP;
        return r;}''',
    'PackageManagerCompat':'public static android.content.res.Resources getResources(Object... a){ProcessRecord.run(true);if(ProcessRecord.broken)throw new RuntimeException("fallback");return new android.content.res.Resources();}',
    'ProxyActivity':'public static class P0{}',
    'ProxyManifest':'public static String getProxyActivity(int i){return "stub";} public static String TransparentProxyActivity(int i){return "transparent";}',
    'ProxyActivityRecord':'''public int mUserId; public ActivityInfo mActivityInfo; public IBinder mActivityRecord;
        public ProxyActivityRecord(int u,ActivityInfo a,Intent i,IBinder b){mUserId=u;mActivityInfo=a;mActivityRecord=b;}
        public static void saveStub(Intent s,Intent i,ActivityInfo a,IBinder b,int u){s.target=i;s.record=b;s.user=u;}'''
    }.get(cls,'')
    parent = {'ActivityInfo':' extends ComponentInfo','Binder':' implements IBinder'}.get(cls,'')
    stub(name, 'class '+cls+parent+'{'+body+'}')
stub('android.os.IBinder','interface IBinder {}')
stub('android.os.IInterface','interface IInterface {}')
stub('android.os.RemoteException','class RemoteException extends Exception {}')
stub('android.content.ComponentName','record ComponentName(String pkg,String name){public String getPackageName(){return pkg;}}')
stub(base+'.core.system.am.Smoke', '''class Smoke {
    static ActivityStack stack;
    static int sequence;
    static Intent view(String name,String uri,int flags){
        Intent i=new Intent(); i.action="VIEW"; i.component=new ComponentName("guest",name);
        i.data=uri; i.flags=flags; return i;
    }
    static void start(Intent i, IBinder from){
        Intent.started=null; stack.startActivityLocked(7,i,null,from,null,-1,0,null);
    }
    static IBinder created(Intent i){return created(i,1);}
    static IBinder created(Intent i,int task){
        assert Intent.started!=null && Intent.started.target==i && Intent.started.user==7;
        IBinder token=new Binder();
        stack.onActivityCreated(new ProcessRecord(),task,token,(ActivityRecord)Intent.started.record);
        return token;
    }
    static IBinder add(String name){
        Intent i=view(name,"old"+(++sequence),0); start(i,null); return created(i);
    }
    static void run(String test){
        stack=new ActivityStack(); var events=ProcessRecord.events; events.clear();
        String a="https://agent.meta.ai/space/Aa?X=%2F&X=+";
        String b="https://agent.meta.ai/space/Bb?Q=%2b#Frag";
        Intent first=view("Handler",a,0x34000000);
        Intent main=view("Main",a,0x26000000); main.extra="_ci_";
        switch(test){
        case "isolatedCold": {
            Intent entry=view("SpaceHandler",a,0x34000000);
            Intent target=view("SpaceMain",a,0x26000000); target.extra="_ci_";
            start(entry,null); IBinder h=created(entry,1);
            start(target,h);
            assert (Intent.started.flags & Intent.FLAG_ACTIVITY_NEW_TASK)!=0;
            assert target.flags==0x26000000 && target.data.equals(a) && target.extra.equals("_ci_");
            created(target,2); break;
        }
        case "staleHandlerTask": {
            // Old builds put Main into Handler's task. Handler has since been destroyed.
            Intent entry=view("SpaceHandler",a,0x34000000); start(entry,null); IBinder h=created(entry);
            Intent target=view("SpaceMain",a,0x26000000);
            ActivityInfo mi=new ActivityInfo(); mi.name="SpaceMain"; mi.launchMode=ActivityInfo.LAUNCH_SINGLE_TOP;
            stack.onActivityCreated(new ProcessRecord(),1,new Binder(),ActivityRecord.create(target,mi,h,7));
            stack.onActivityDestroyed(7,h);
            Intent next=view("SpaceHandler",b,0x34000000); start(next,null);
            assert events.isEmpty() && Intent.started!=null && Intent.started.target==next;
            assert (Intent.started.flags & Intent.FLAG_ACTIVITY_NEW_TASK)!=0;
            break;
        }
        case "liveHandler": {
            Intent entry=view("SpaceHandler",a,0x34000000); start(entry,null); IBinder h=created(entry);
            Intent next=view("SpaceHandler",b,0x34000000); start(next,null);
            assert events.equals(java.util.List.of(h,next)) && Intent.started==null; break;
        }
        case "sameSpaceTwice":
        case "isolatedSwitch": {
            IBinder m=null;
            // Start with a live Main, then forward two distinct requests for the same URI.
            String[] links="sameSpaceTwice".equals(test) ? new String[]{a,a} : new String[]{a,b,a};
            if("sameSpaceTwice".equals(test)){
                Intent original=view("SpaceMain",null,0x10008000); original.action="MAIN";
                start(original,null); m=created(original,2);
            }
            for(String uri:links){
                events.clear();
                Intent entry=view("SpaceHandler",uri,0x34000000); start(entry,null);
                IBinder h=created(entry,1);
                Intent target=view("SpaceMain",uri,0x26000000); target.extra="_ci_"; start(target,h);
                if(m==null){
                    assert (Intent.started.flags & Intent.FLAG_ACTIVITY_NEW_TASK)!=0;
                    m=created(target,2);
                } else {
                    assert Intent.started==null && events.equals(java.util.List.of(m,target));
                }
                assert target.flags==0x26000000 && uri.equals(target.data) && "_ci_".equals(target.extra);
                stack.onFinishActivity(7,h); stack.onActivityDestroyed(7,h);
            } break;
        }
        case "cold":
            start(first,null); IBinder handler=created(first);
            start(main,handler); created(main);
            assert a.equals(first.data)&&a.equals(main.data)&&main.extra.equals("_ci_")
                &&first.flags==0x34000000&&main.flags==0x26000000; break;
        case "background":
            IBinder old=add("Main"), above=add("Chat");
            start(main,above); assert events.equals(java.util.List.of(above,old,main)); break;
        case "switch":
            IBinder live=add("Main");
            for(String uri:new String[]{a,b,a}){
                Intent next=view("Main",uri,0x26000000); next.extra="_ci_";
                events.clear(); start(next,null);
                assert events.equals(java.util.List.of(live,next))&&uri.equals(next.data)&&"_ci_".equals(next.extra);
            } break;
        case "handoff":
            start(first,null); IBinder firstHandler=created(first);
            start(main,firstHandler); IBinder existing=created(main);
            stack.onFinishActivity(7,firstHandler);
            Intent second=view("Handler",b,0x34000000);
            start(second,null); IBinder secondHandler=created(second);
            Intent forward=view("Main",b,0x26000000);forward.extra="_ci_";
            start(forward,secondHandler);
            assert events.equals(java.util.List.of(secondHandler,existing,forward));
            assert b.equals(forward.data)&&forward.flags==0x26000000;break;
        case "finishing":
            IBinder dead=add("Handler"); add("Main"); stack.onFinishActivity(7,dead);
            start(first,null); created(first); assert events.isEmpty(); break;
        case "duplicates":
            add("Main"); IBinder newest=add("Main"); start(main,null);
            assert events.equals(java.util.List.of(newest,main)); break;
        case "otherTask":
            IBinder local=add("Main"); ActivityInfo otherInfo=new ActivityInfo();
            otherInfo.name="Main"; otherInfo.taskAffinity="separate";
            stack.onActivityCreated(new ProcessRecord(),2,new Binder(),ActivityRecord.create(main,otherInfo,null,7));
            start(main,null);assert events.equals(java.util.List.of(local,main));break;
        case "otherUser":
            IBinder foreign=new Binder(); ActivityInfo info=new ActivityInfo(); info.name="Main";
            stack.onActivityCreated(new ProcessRecord(),1,foreign,ActivityRecord.create(main,info,null,9));
            start(main,null); assert Intent.started.user==7 && events.isEmpty(); break;
        case "claimedRoot":case "changedRoot":case "wrongCaller":case "finishedRoot":case "wrongToken":case "ordinaryRoot": {
            ActivityInfo ai=new ActivityInfo();ai.name="Main";
            ActivityRecord rec=ActivityRecord.create(main,ai,null,7);
            IBinder token=new Binder(); ProcessRecord owner=new ProcessRecord();
            stack.onActivityCreated(owner,1,token,rec);
            if(!test.equals("ordinaryRoot")) stack.noteDualClaim(rec);
            if(test.equals("finishedRoot"))rec.finished=true;
            if(test.equals("changedRoot"))stack.onActivityCreated(owner,1,new Binder(),ActivityRecord.create(first,ai,null,7));
            int count=android.app.ActivityManager.reads;
            stack.onActivityResumed(7,test.equals("wrongToken")?new Binder():token,test.equals("wrongCaller")?new ProcessRecord():owner);
            assert android.app.ActivityManager.reads-count==(test.equals("claimedRoot")?0:1);
            int again=android.app.ActivityManager.reads;
            stack.onActivityResumed(7,token,owner);
            assert android.app.ActivityManager.reads==again+1;
            break;
        }
        case "dualTheme": {
            ActivityInfo themeInfo=new ActivityInfo();themeInfo.name="Main";
            ActivityRecord r=stack.newActivityRecord(main,themeInfo,null,7);
            ProcessRecord.transparent=true;ProcessRecord.measure=true;
            long before=System.nanoTime();
            Intent shadow=stack.startDualActivityProcess(7,main,themeInfo,r);
            long elapsed=(System.nanoTime()-before)/1000000;
            ProcessRecord.measure=false;
            assert (ProcessRecord.themeStart < ProcessRecord.processEnd)!=Boolean.getBoolean("previous");
            assert shadow.component.name().equals("transparent") && shadow.target==main && shadow.user==7 && shadow.record==r;
            System.out.println("THEME wall_ms="+elapsed);
            ProcessRecord.broken=true;
            shadow=stack.startDualActivityProcess(7,main,themeInfo,r);
            assert shadow.component.name().equals("stub") && shadow.target==main && shadow.record==r;
            ProcessRecord.broken=ProcessRecord.transparent=false;
            ProcessRecord.fail=true;
            try { stack.startDualActivityProcess(7,main,themeInfo,r);throw new AssertionError(); }
            catch(RuntimeException expected){} finally{ProcessRecord.fail=false;}
            break;
        }
        case "launcher":
            Intent app=view("Main",null,0x10000000);app.action="MAIN";
            start(app,null);created(app);start(app,null);assert Intent.started==null&&events.isEmpty(); break;
        }
    }
    public static void main(String[] args){
        int failed=0;
        for(String test:"isolatedCold staleHandlerTask liveHandler isolatedSwitch sameSpaceTwice cold background switch handoff finishing duplicates otherTask otherUser launcher dualTheme claimedRoot changedRoot wrongCaller wrongToken finishedRoot ordinaryRoot".split(" ")){
            try{run(test);System.out.println("PASS "+test);}
            catch(AssertionError e){failed++;System.out.println("FAIL "+test);}
        }
        if(failed>0)System.exit(1);
    }
}''')
if previous:
    smoke=out/"Smoke.java"
    text=smoke.read_text()
    text=text[:text.index('        case "claimedRoot"')]+text[text.index('        case "dualTheme"'):]
    smoke.write_text(text.replace('dualTheme claimedRoot changedRoot wrongCaller wrongToken finishedRoot ordinaryRoot','dualTheme'))
subprocess.run(['java','com.sun.tools.javac.Main','-d',str(out),*map(str,out.glob('*.java'))],check=True)
subprocess.run(['java','-ea','-Dprevious='+"false",'-cp',str(out),base+'.core.system.am.Smoke'],check=True)
