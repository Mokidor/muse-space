"""Run actual probe with JVM doubles. Does not exercise Binder or Parcel."""
import subprocess
import tempfile
from pathlib import Path

base = 'top.niunaijun.blackbox'
pkg = base + '.fake.delegate'
src = Path(__file__).resolve().parents[1] / 'Bcore/src/main/java' / pkg.replace('.', '/')
sources = {
    'android.os.Build': 'class Build {public static class VERSION {public static int SDK_INT=37;}}',
    'android.app.ActivityManager': '''class ActivityManager {
        public static final class PendingIntentInfo implements android.os.Parcelable {
            public final String owner;
            public int remaining=12, writes;
            public PendingIntentInfo(String owner){this.owner=owner;}
            public void writeToParcel(android.os.Parcel copy,int flags){
                writes++;
                if (remaining<0) throw new IllegalStateException("SECRET");
                copy.pkg=owner; copy.bytes=remaining;
            }
        }
    }''',
    'android.os.SystemClock': 'class SystemClock {public static long now; public static long elapsedRealtime(){return now;}}',
    'android.os.IBinder': 'interface IBinder {}',
    'android.os.IInterface': 'interface IInterface {IBinder asBinder();}',
    'android.os.Parcel': '''class Parcel {
        public String pkg; public int bytes;
        public String readString(){return pkg;}
        public int dataAvail(){return bytes;}
        public IBinder token;
        public static Parcel obtain(){return new Parcel();}
        public void setDataPosition(int n){}
        public IBinder readStrongBinder(){return token;}
        public void recycle(){}
    }''',
    'android.os.Parcelable': 'interface Parcelable {void writeToParcel(Parcel p,int flags);}',
    'android.os.Bundle': '''class Bundle {
        public Object value;
        public boolean bad;
        public boolean containsKey(String key){return "_ci_".equals(key);}
        public Object get(String key){if(bad)throw new RuntimeException("SECRET");return value;}
        public ClassLoader getClassLoader(){return getClass().getClassLoader();}
    }''',
    'android.app.PendingIntent': '''class PendingIntent {
        public android.os.IBinder token=new android.os.IBinder(){};
        public PendingIntent getIntentSender(){return this;}
        public void writeToParcel(android.os.Parcel out,int flags){out.token=token;}
        public int queries;
        public Object reply;
        public Runnable between;
        public void query(){
            queries++;
            var match=top.niunaijun.blackbox.fake.delegate.SpaceSenderScope.observe(new Object[]{(android.os.IInterface)()->token});
            if(between!=null)between.run();
            if(match!=null)match.creatorResult(reply);
        }
        public java.util.function.Supplier<Object> system;
        public String getCreatorPackage(){
            if(system==null){query();return "SECRET.host";}
            var info=(ActivityManager.PendingIntentInfo)system.get();
            return info==null?null:info.owner;
        }
        public boolean isImmutable(){query(); return false;}
    }''',
    'android.app.Activity': '''class Activity {
        public android.content.Intent current;
        public android.content.Intent getIntent(){return current;}
    }''',
    'android.content.Intent': '''class Intent {
        public static final String ACTION_VIEW="VIEW";
        public String action=ACTION_VIEW, data="https://agent.meta.ai/space/SeCRET?q=Ab%2F", pkg="com.facebook.aura";
        public int flags=0x26000000;
        public android.os.Bundle b=new android.os.Bundle();
        public Intent(){}
        public Intent(Intent i){data=i.data; action=i.action; pkg=i.pkg; flags=i.flags; b=i.b;}
        public String getAction(){return action;}
        public String getDataString(){return data;}
        public Intent getComponent(){return this;}
        public String getClassName(){return "x.AuraMainActivity";}
        public String getPackageName(){return pkg;}
        public android.os.Bundle getExtras(){return b;}
    }''',
    'com.android.internal.content.ReferrerIntent': 'class ReferrerIntent extends android.content.Intent {}',
    base+'.app.BActivityThread': '''class BActivityThread {
        public static String getAppPackageName(){return "com.facebook.aura";}
        public static int user=7; public static int getUserId(){return user;}
        public static Class<?> getApplication(){return BActivityThread.class;}
    }''',
    base+'.BlackBoxCore': 'class BlackBoxCore {public static String getHostPkg(){return "SECRET.host";}}',
    base+'.SpaceTrace': '''class SpaceTrace {
        public static boolean on=true;
        public static String log="";
        public static boolean enabled(){return on;}
        public static void event(String pkg,int user,String stage,android.content.Intent i){
            assert user==7 && i==null;
            log+=stage+"\\n";
        }
    }''',
    pkg+'.AuraMainActivity': 'class AuraMainActivity extends android.app.Activity {}',
    pkg+'.Check': '''class Check {
        // Synthetic consumers only. These are NOT implementations of the guest router.
        // Exercise the actual monitoring code with one identical framework reply.
        static String observeConsumer(int mode) throws Exception {
            var a=new AuraMainActivity();
            var i=new android.content.Intent();
            var pi=new android.app.PendingIntent();
            i.b.value=pi;
            pi.reply=new android.app.ActivityManager.PendingIntentInfo("SECRET.host");
            top.niunaijun.blackbox.SpaceTrace.log="";
            String owner;
            int outcome=0;
            try(var scope=SpaceSenderScope.begin(a,"newintent",i)){
                owner=pi.getCreatorPackage();
                if(mode==0 && !owner.equals(i.getPackageName())) outcome=1; // source rejection
                if(mode==1 && owner!=null) outcome=2; // accepted, no route match
                if(mode==2) outcome=3; // local navigation request, no page observed
                if(mode==3) outcome=4; // source ignored
                i.data=null;
            }
            if(mode==4){
                int[] workerResult={0};
                Thread t=new Thread(()->{
                    SpaceLookupWindow.packageLookup(owner,false,true);
                    if(!owner.equals(i.getPackageName()))workerResult[0]=5;
                });
                t.start();t.join();outcome=workerResult[0];
            }
            if(mode==5){
                SpaceLookupWindow.packageLookup(owner,false,true);
                outcome=6; // same reader thread, live window
            }
            assert outcome==mode+1 && pi.queries==1 && i.data==null;
            SpaceLookupWindow.end(a);
            return top.niunaijun.blackbox.SpaceTrace.log;
        }
        public static void main(String[] args) throws Exception {
            String baseline=observeConsumer(0);
            assert baseline.contains("creator=container") && baseline.contains("same=1 creatorGetter=1");
            for(int mode=1;mode<=4;mode++)assert baseline.equals(observeConsumer(mode));
            assert observeConsumer(5).contains("hostPackage found=true");
            System.out.println("PASS identical probe output for synthetic reject, no route, submit, ignore and cross-thread decision; reader-thread lookup visible");
            top.niunaijun.blackbox.SpaceTrace.log="";
            AuraMainActivity a=new AuraMainActivity();
            var i=new com.android.internal.content.ReferrerIntent();
            a.current=i;
            i.b.value=new android.app.PendingIntent();
            SpaceIntentProbe.sending(i);
            SpaceIntentProbe.creating(a);
            var d=SpaceIntentProbe.forDelivery(a,i);
            assert d.getClass()==android.content.Intent.class && d!=i && a.current==i;
            assert d.data.equals(i.data) && d.flags==i.flags && d.b.value==i.b.value;
            assert SpaceIntentProbe.forDelivery(a,d)==d;
            var pi=(android.app.PendingIntent)i.b.value;
            assert pi.queries==0;
            try(var outer=SpaceSenderScope.begin(a,"create",null)){
                assert pi.queries==0;
                pi.getCreatorPackage();
                new android.app.PendingIntent().query();
                try(var inner=SpaceSenderScope.begin(a,"resume",null)){pi.query();}
                pi.isImmutable();
                pi.query();
            }
            String result=top.niunaijun.blackbox.SpaceTrace.log;
            assert result.contains("sender.create target=true calls=4 same=3 creatorGetter=1 otherGetter=1 unknown=1");
            assert result.contains("sender.resume target=false calls=1 same=0");
            try(var scope=SpaceSenderScope.begin(a,"newintent",d)){
                top.niunaijun.blackbox.app.BActivityThread.user=8;
                pi.query();
            }
            top.niunaijun.blackbox.app.BActivityThread.user=7;
            assert result.equals(top.niunaijun.blackbox.SpaceTrace.log);
            try(var scope=SpaceSenderScope.begin(a,"newintent",d)){pi.getCreatorPackage();}
            assert top.niunaijun.blackbox.SpaceTrace.log.contains("sender.newintent target=true calls=1 same=1 creatorGetter=1");
            assert top.niunaijun.blackbox.SpaceTrace.log.contains("lookup.newintent sender callback=newintent getter=package");
            try(var scope=SpaceSenderScope.begin(a,"create",null)){}
            String before=top.niunaijun.blackbox.SpaceTrace.log;
            SpaceLookupWindow.packageLookup("SECRET.host",false,false);
            new android.app.PendingIntent().query();
            assert before.equals(top.niunaijun.blackbox.SpaceTrace.log);
            android.os.SystemClock.now=180;
            Thread worker=new Thread(()->{
                pi.getCreatorPackage();
                SpaceLookupWindow.packageLookup("SECRET.unrelated",false,true);
                SpaceLookupWindow.packageLookup("SECRET.host",false,false);
                SpaceLookupWindow.packageLookup("SECRET.host",false,true);
            });
            worker.start();worker.join();
            String after=top.niunaijun.blackbox.SpaceTrace.log.substring(before.length());
            assert after.contains("lookup.create sender callback=outside getter=package ms=180");
            assert after.contains("lookup.create hostPackage found=false ms=180") && !after.contains("found=true");
            SpaceLookupWindow.packageLookup("SECRET.host",true,true);
            assert !top.niunaijun.blackbox.SpaceTrace.log.contains("hostApplication");
            try(var scope=SpaceSenderScope.begin(a,"newintent",d)){}
            android.os.SystemClock.now+=3000;
            before=top.niunaijun.blackbox.SpaceTrace.log;
            pi.getCreatorPackage();
            assert before.equals(top.niunaijun.blackbox.SpaceTrace.log);
            try(var scope=SpaceSenderScope.begin(a,"create",null)){}
            SpaceLookupWindow.end(a);
            before=top.niunaijun.blackbox.SpaceTrace.log;
            pi.query();
            assert before.equals(top.niunaijun.blackbox.SpaceTrace.log);
            // Existing getCreatorPackage only. Match one sender, user, thread and live window.
            for(String kind:new String[]{"container","muse","other","absent","unknown","noReply","bad","changed"}){
                String owner=kind.equals("container")?"SECRET.host":kind.equals("muse")?"com.facebook.aura":
                        kind.equals("absent")?null:"SECRET.other";
                var info=new android.app.ActivityManager.PendingIntentInfo(owner);
                if(kind.equals("bad"))info.remaining=-1;
                if(kind.equals("changed"))info.remaining=16;
                pi.reply=kind.equals("noReply")?null:kind.equals("unknown")?new Object():info;
                before=top.niunaijun.blackbox.SpaceTrace.log;
                int calls=pi.queries;
                try(var scope=SpaceSenderScope.begin(a,"newintent",d)){
                    var unrelated=new android.app.PendingIntent();
                    unrelated.reply=info; unrelated.getCreatorPackage();
                    assert info.writes==0;
                    pi.getCreatorPackage();
                }
                assert pi.queries==calls+1;
                assert info.writes==(pi.reply==info?1:0);
                String expected=kind.equals("bad")||kind.equals("changed")?"unknown":kind;
                after=top.niunaijun.blackbox.SpaceTrace.log.substring(before.length());
                assert after.contains("lookup.newintent creator="+expected+" ms=") : after;
                assert after.indexOf("creator=")==after.lastIndexOf("creator=");
                assert !after.contains("com.facebook.aura") && !after.contains("SECRET");
            }
            var reply=new android.app.ActivityManager.PendingIntentInfo("SECRET.host");
            pi.reply=reply;
            try(var scope=SpaceSenderScope.begin(a,"create",null)){}
            before=top.niunaijun.blackbox.SpaceTrace.log;
            pi.isImmutable();
            assert reply.writes==0;
            for(Runnable change:new Runnable[]{()->SpaceLookupWindow.end(a),
                ()->top.niunaijun.blackbox.app.BActivityThread.user=8,
                ()->android.os.SystemClock.now+=3000,
                ()->top.niunaijun.blackbox.SpaceTrace.on=false}){
                try(var scope=SpaceSenderScope.begin(a,"create",null)){}
                pi.between=change;
                pi.getCreatorPackage();
                top.niunaijun.blackbox.app.BActivityThread.user=7;
                top.niunaijun.blackbox.SpaceTrace.on=true;
            }
            assert reply.writes==0;
            assert !top.niunaijun.blackbox.SpaceTrace.log.substring(before.length()).contains("creator=");
            pi.between=null;
            try(var scope=SpaceSenderScope.begin(a,"create",null)){}
            Thread delayed=new Thread(()->pi.getCreatorPackage());
            delayed.start();delayed.join();
            assert reply.writes==1 && top.niunaijun.blackbox.SpaceTrace.log.contains("lookup.create creator=container");
            System.out.println("PASS creator classification, no extra queries, unrelated sender, malformed response, delayed read, expiration, user change, stop, opt-out and redaction");
            i.b.value="SECRET";
            SpaceIntentProbe.sending(i);
            i.b.bad=true;
            SpaceIntentProbe.sending(i);
            String log=top.niunaijun.blackbox.SpaceTrace.log;
            assert log.contains("envelope.create") && log.contains("envelope.receive wrap=referrer");
            assert log.contains("envelope.deliver wrap=plain") && log.contains("ciType=pending");
            assert log.contains("ciType=string") && log.contains("ciType=unreadable");
            assert !log.toLowerCase().contains("secret") && !log.contains("https");
            i.action="MAIN";
            assert SpaceSenderScope.begin(a,"newintent",i)==null;
            assert SpaceIntentProbe.forDelivery(a,i)==i;
            i.action="VIEW"; i.pkg="other";
            assert SpaceIntentProbe.forDelivery(a,i)==i;
            i.pkg="com.facebook.aura";
            assert SpaceIntentProbe.forDelivery(new android.app.Activity(),i)==i;
            top.niunaijun.blackbox.SpaceTrace.on=false;
            assert SpaceIntentProbe.forDelivery(a,i)==i;
            assert log.equals(top.niunaijun.blackbox.SpaceTrace.log);
            System.out.println("PASS delayed query, expiry, same thread, stop, passive sender, nesting, getter categories, cross-user guard, envelope: scope, wrapper, fields, cold probe, unreadable, redaction");
        }
    }'''
}
from identity_callback import callback_fixture
sources[pkg+'.CallbackCheck']=callback_fixture(src,pkg)
from identity_trace import identity_doubles
sources.update(identity_doubles(src,pkg))
with tempfile.TemporaryDirectory() as tmp:
    files=[src/'IdentityTrace.java',src/'SpaceIntentProbe.java',src/'SpaceSenderScope.java',src/'SpaceLookupWindow.java']
    for name, code in sources.items():
        package, cls=name.rsplit('.',1)
        file=Path(tmp)/(cls+'.java')
        file.write_text('package '+package+'; '+('' if code.startswith('import ') else 'public ')+code)
        files.append(file)
    subprocess.run(['java','com.sun.tools.javac.Main','-d',tmp,*files],check=True)
    subprocess.run(['java','-ea','-cp',tmp,pkg+'.Check'],check=True)

    subprocess.run(['java','-ea','-cp',tmp,pkg+'.IdentityCheck'],check=True)
    subprocess.run(['java','-ea','-cp',tmp,pkg+'.CallbackCheck'],check=True)
