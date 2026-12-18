"""JVM check of the actual stopped-Activity queue, independent of Android runtime."""
import subprocess
import tempfile
from pathlib import Path

base = 'top.niunaijun.blackbox'
pkg = base + '.fake.delegate'
src = Path(__file__).resolve().parents[1] / 'Bcore/src/main/java' / pkg.replace('.', '/')
sources = {
    'android.os.Build': '''class Build {
        public static class VERSION { public static int SDK_INT=37; }
    }''',
    base+'.app.configuration.AppLifecycleCallback': '''class AppLifecycleCallback {
        public void onActivityPostStarted(android.app.Activity a){}
        public void onActivityPreResumed(android.app.Activity a){}
    }''',
    'android.app.Application': '''class Application {
        public final java.util.List<top.niunaijun.blackbox.app.configuration.AppLifecycleCallback> observers=new java.util.ArrayList<>();
        public void registerActivityLifecycleCallbacks(top.niunaijun.blackbox.app.configuration.AppLifecycleCallback c){observers.add(c);}
        public void unregisterActivityLifecycleCallbacks(top.niunaijun.blackbox.app.configuration.AppLifecycleCallback c){observers.remove(c);}
        public void post(Activity a){for(var c:java.util.List.copyOf(observers))c.onActivityPostStarted(a);}
        public void pre(Activity a){for(var c:java.util.List.copyOf(observers))c.onActivityPreResumed(a);}
    }''',
    'android.app.Activity': '''class Activity {
        public boolean finishing, destroyed;
        static final Application app=new Application();
        public Application getApplication(){return app;}
        public boolean isFinishing(){return finishing;}
        public boolean isDestroyed(){return destroyed;}
    }''',
    'android.content.Intent': '''class Intent {
        public static final String ACTION_VIEW="VIEW";
        public String action=ACTION_VIEW, data;
        public Intent(String d){data=d;}
        public String getAction(){return action;}
        public String getDataString(){return data;}
    }''',
    base+'.SpaceTrace': '''class SpaceTrace {
        public static boolean enabled(){return true;}
        public static final java.util.List<String> events=new java.util.ArrayList<>();
        public static void activity(Object... args){events.add((String)args[1]);}
    }''',
    base+'.app.BActivityThread': '''class BActivityThread {
        public static int user=5;
        public static int getUserId(){return user;}
        public static String getAppPackageName(){return "com.facebook.aura";}
    }''',
    pkg+'.AuraMainActivity': 'class AuraMainActivity extends android.app.Activity {}',
    pkg+'.BaseInstrumentationDelegate': '''
    class BaseInstrumentationDelegate {
        final StoppedSpaceIntents q=new StoppedSpaceIntents();
        final java.util.List<Object> received=new java.util.ArrayList<>();
        void callActivityOnNewIntent(android.app.Activity a,android.content.Intent i){
            if(!q.defer(a,i))received.add(i);
        }
    }''',
    pkg+'.Check': '''class Check {
        public static void main(String[] args){
            var ins=new BaseInstrumentationDelegate();
            var q=ins.q;
            var a=new AuraMainActivity();
            var b=new AuraMainActivity();
            String uri="https://agent.meta.ai/space/AbC?x=%2F&x=+";
            var app=a.getApplication();
            var phases=top.niunaijun.blackbox.SpaceTrace.events;
            var early=new BaseInstrumentationDelegate();
            var one=new android.content.Intent(uri);
            var two=new android.content.Intent(uri+"#2");
            early.q.stop(a);
            early.callActivityOnNewIntent(a,one);
            early.q.started(a,early);
            early.q.started(a,early);
            early.callActivityOnNewIntent(a,two);
            assert app.observers.size()==1;
            var stale=app.observers.get(0);
            app.post(b); app.pre(b);
            assert early.received.isEmpty() && app.observers.size()==1;
            app.post(a); app.post(a);
            assert early.received.equals(java.util.List.of(one,two));
            assert one.data.equals(uri) && two.data.equals(uri+"#2");
            app.pre(a);
            early.q.beforeResume(a,early);
            assert app.observers.isEmpty() && early.received.size()==2;
            assert phases.equals(java.util.List.of("deferred","deferred","postStarted","postStartDelivery","postStartDelivery","preResumed"));
            early.q.stop(a); early.callActivityOnNewIntent(a,one); early.q.started(a,early);
            stale.onActivityPostStarted(a); stale.onActivityPreResumed(a);
            assert app.observers.size()==1 && early.received.size()==2;
            early.q.destroy(a); app.post(a); app.pre(a);
            assert app.observers.isEmpty() && early.received.size()==2;
            early.q.stop(a); early.callActivityOnNewIntent(a,one); early.q.started(a,early);
            top.niunaijun.blackbox.app.BActivityThread.user=6;
            app.post(a); app.pre(a); early.q.beforeResume(a,early);
            top.niunaijun.blackbox.app.BActivityThread.user=5;
            assert app.observers.isEmpty() && early.received.size()==2;
            early.q.stop(a); early.callActivityOnNewIntent(a,one); early.q.started(a,early);
            a.finishing=true;
            app.post(a); early.q.destroy(a);
            a.finishing=false;
            assert app.observers.isEmpty() && early.received.size()==2;
            android.os.Build.VERSION.SDK_INT=28;
            early.q.stop(a); early.callActivityOnNewIntent(a,one); early.q.started(a,early);
            app.post(a); app.pre(a);
            assert app.observers.isEmpty() && early.received.size()==2;
            early.q.beforeResume(a,early);
            assert early.received.size()==3 && phases.get(phases.size()-1).equals("beforeResumeDelivery");
            android.os.Build.VERSION.SDK_INT=37;
            System.out.println("PASS post-start FIFO before pre-resume, single delivery, stale callbacks, activity/user isolation, cleanup and API 28 fallback");
            // Two stop/resume cycles for one Main. Mutating the first delivered
            // Intent must not affect the next dispatch of the same URI.
            var repeated=new BaseInstrumentationDelegate();
            for(int k=0;k<2;k++){
                var request=new android.content.Intent(uri);
                repeated.q.stop(a);
                repeated.callActivityOnNewIntent(a,request);
                repeated.q.started(a,repeated);
                assert repeated.received.size()==k;
                repeated.q.beforeResume(a,repeated);
                repeated.q.beforeResume(a,repeated);
                assert repeated.received.size()==k+1 && repeated.received.get(k)==request;
                assert uri.equals(request.data);
                request.data=null;
            }
            assert repeated.received.get(0)!=repeated.received.get(1);
            System.out.println("PASS same URI twice, one delivery per stop/resume, independent Intent data");
            var first=new android.content.Intent(uri);
            var second=new android.content.Intent(uri+"#second");
            assert !q.defer(a,first);
            q.stop(a);
            assert !q.defer(b,first);
            var launcher=new android.content.Intent(uri);
            launcher.action="MAIN";
            assert !q.defer(a,launcher);
            assert !q.defer(a,new android.content.Intent("https://agent.meta.ai/chat"));
            ins.callActivityOnNewIntent(a,first);
            q.started(a,ins);
            assert ins.received.isEmpty();
            // A second link between start and resume must not overtake the first.
            ins.callActivityOnNewIntent(a,second);
            q.stop(b); q.started(b,ins);
            assert !q.defer(b,second);
            q.beforeResume(b,ins);
            assert ins.received.isEmpty();
            q.beforeResume(a,ins);
            q.beforeResume(a,ins);
            assert ins.received.equals(java.util.List.of(first,second));
            assert uri.equals(first.data);
            q.stop(a); assert q.defer(a,first); q.started(a,ins); q.destroy(a); q.beforeResume(a,ins);
            q.stop(a); assert q.defer(a,first); a.finishing=true; q.beforeResume(a,ins);
            q.stop(b); assert q.defer(b,second); q.started(b,ins); b.destroyed=true;
            q.beforeResume(b,ins);
            b.destroyed=false;
            q.stop(b); assert q.defer(b,second); q.started(b,ins);
            top.niunaijun.blackbox.app.BActivityThread.user=6;
            q.beforeResume(b,ins);
            assert ins.received.size()==2 && app.observers.isEmpty();
            System.out.println("PASS immediate, defer past start, FIFO through resume, once, URI, MAIN, unrelated, instance, destroy, finish, user");
        }
    }'''
}
with tempfile.TemporaryDirectory() as tmp:
    files=[src/'StoppedSpaceIntents.java']
    for name, code in sources.items():
        package, cls=name.rsplit('.',1)
        file=Path(tmp)/(cls+'.java')
        file.write_text('package '+package+'; public '+code)
        files.append(file)
    subprocess.run(['java','com.sun.tools.javac.Main','-d',tmp,*files],check=True)
    subprocess.run(['java','-ea','-cp',tmp,pkg+'.Check'],check=True)
