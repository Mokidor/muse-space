"""JVM doubles for tests/intent_envelope.py. No device, real package or credential data."""
def identity_doubles(src, pkg):
    service=(src.parent/'frameworks/BPackageManager.java').read_text()
    proxy=(src.parent/'service/IPackageManagerProxy.java').read_text()
    def method(text, sig):
        i=text.index(sig)
        return text[i:text.index('\n    }', i)+6]
    methods='\n'.join(method(service,'public '+typ+' '+name+'(')+'\n'+method(service,'private '+typ+' query'+name[3:]+'(')
                      for typ,name in (('PackageInfo','getPackageInfo'),('ApplicationInfo','getApplicationInfo'),('String[]','getPackagesForUid')))
    dispatch=method(proxy,'public Object invoke(Object proxy, Method method, Object[] args)')
    # Exercise the actual outer proxy and BPackageManager methods with a fake service.
    fixture="""class IdentityCheck {
        static class RemoteException extends Exception {}
        static class BActivityThread {static int getUserId(){return 7;}}
        static class ApplicationInfo {}
        static class IBPackageManagerService {
            int mode=0, calls;
            final RuntimeException failure=new SecurityException("SECRET");
            final android.content.pm.PackageInfo good=new android.content.pm.PackageInfo();
            final ApplicationInfo app=new ApplicationInfo();
            final String[] some={"SECRET"};
            void check() throws RemoteException {
                calls++;
                if(mode==1)throw new RemoteException();
                if(mode==2)throw failure;
            }
            android.content.pm.PackageInfo getPackageInfo(String p,int flags,int u)throws RemoteException{
                check();assert p.equals("SECRET") && flags==99 && u==7;return mode==3?null:good;
            }
            ApplicationInfo getApplicationInfo(String p,int flags,int u)throws RemoteException{check();return mode==3?null:app;}
            String[] getPackagesForUid(int u,int user)throws RemoteException{check();assert u==948372 && user==7;return mode==3?new String[0]:some;}
        }
        static class Client {
            IBPackageManagerService s=new IBPackageManagerService();
            IBPackageManagerService getServiceWithFallback(){ return s.mode==4?null:s; }
            IBPackageManagerService getService(){return s;}
            final android.content.pm.PackageInfo alt=new android.content.pm.PackageInfo();
            final ApplicationInfo altApp=new ApplicationInfo();
            ApplicationInfo createFallbackApplicationInfo(String p,int f,int u){return altApp;}
            android.content.pm.PackageInfo createFallbackPackageInfo(String p,int f,int u){return alt;}
            METHODS
        }
        static class Parent {
            Client client=new Client();
            public Object invoke(Object proxy,java.lang.reflect.Method method,Object[] args) throws Throwable {
                if(method.getName().equals("getPackageInfo")){
                    var r=client.getPackageInfo("SECRET",99,7);
                    SpaceLookupWindow.packageLookup("SECRET.host",false,r!=null);
                    return r;
                }
                if(method.getName().equals("getApplicationInfo"))return client.getApplicationInfo("SECRET",99,7);
                return client.getPackagesForUid(948372);
            }
        }
        static class Proxy extends Parent { DISPATCH }
        static Object call(Proxy p,String op)throws Throwable {
            for(var m:Client.class.getDeclaredMethods())if(m.getName().equals(op))return p.invoke(null,m,null);
            throw new AssertionError();
        }
        static String log(){return android.util.Log.text;}
        static void contains(String s){assert log().contains(s):s+" missing in "+log();}
        public static void main(String[] args)throws Throwable {
            var a=new AuraMainActivity();
            var i=new android.content.Intent();
            var pi=new android.app.PendingIntent();
            pi.reply=new android.app.ActivityManager.PendingIntentInfo("SECRET.host"); i.b.value=pi;
            var p=new Proxy(); var s=p.client.s;
            assert call(p,"getPackageInfo")==s.good && log().isEmpty();
            s.calls=0;
            var scope=SpaceSenderScope.begin(a,"newintent",i);
            assert call(p,"getApplicationInfo")==s.app;
            contains("lane=delivery at=callback seen=false");
            pi.getCreatorPackage();
            contains("anchor getter=package");contains("reply creator=container");
            assert call(p,"getPackageInfo")==s.good;
            contains("seen=true target=host src=service cause=none result=present legacy=absent modern=absent");
            s.good.signatures=new Object[0];s.good.signingInfo=new android.content.pm.SigningInfo();
            assert call(p,"getPackageInfo")==s.good;
            contains("legacy=empty modern=present");
            s.good.signingInfo.bad=true;
            assert call(p,"getPackageInfo")==s.good;
            contains("legacy=empty modern=unknown");
            assert call(p,"getPackagesForUid")==s.some;contains("result=nonempty");
            s.mode=1;
            assert call(p,"getPackageInfo")==p.client.alt;
            contains("src=fallback cause=remote result=present legacy=absent modern=absent");
            assert ((String[])call(p,"getPackagesForUid")).length==0;
            contains("src=fallback cause=remote result=empty");
            s.mode=2;
            assert call(p,"getApplicationInfo")==p.client.altApp;
            contains("src=fallback cause=other result=present");
            try{call(p,"getPackagesForUid");throw new AssertionError();}catch(SecurityException e){assert e==s.failure;}
            contains("result=threw");
            s.mode=3;
            assert call(p,"getApplicationInfo")==null;
            assert ((String[])call(p,"getPackagesForUid")).length==0;
            contains("src=service cause=none result=null");contains("src=service cause=none result=empty");
            s.mode=4;assert call(p,"getPackageInfo")==p.client.alt;
            contains("src=fallback cause=unavailable result=present");
            assert s.calls==11 && pi.queries==1;
            scope.close();contains("callback_end");
            s.mode=0;
            Thread t=new Thread(()->{assert p.client.getPackagesForUid(948372)==s.some;});
            t.start();t.join();contains("op=reverse via=client lane=other at=post seen=true");
            SpaceLookupWindow.end(a);contains("started=13 finished=13 overflow=false anchor=true");
            String previous=log();
            call(p,"getPackageInfo");assert previous.equals(log());
            var w=IdentityTrace.open(a,"create",false);
            for(int n=0;n<130;n++)call(p,"getApplicationInfo");
            android.os.SystemClock.now+=3000;
            call(p,"getPackageInfo");contains("end reason=timeout started=128 finished=128 overflow=true anchor=false");
            w=IdentityTrace.open(a,"create",true);
            var old=IdentityTrace.begin(Op.pkg,false);
            IdentityTrace.open(a,"newintent",true);
            contains("end reason=replace started=1 finished=0");
            previous=log();old.done(true,s.good);assert previous.equals(log());
            android.util.Log.fail=true;
            assert call(p,"getPackageInfo")==s.good;
            android.util.Log.fail=false;
            IdentityTrace.end(a);
            assert !log().contains("SECRET") && !log().contains("948372") && !log().contains("https") && !log().contains("com.facebook");
            System.out.println("PASS identity: service, fallback reasons, existing material only, exceptions preserved, no extra calls, isolation, late queries, limits and redaction");
        }
    }"""
    imports="""import android.content.pm.PackageInfo;
    import java.lang.reflect.Method;
    import PKG.IdentityTrace.Op;
    import PKG.IdentityTrace.Source;
    import PKG.IdentityTrace.Fault;
    public """.replace("PKG",pkg)
    return {
       'android.os.Handler':'class Handler {public Handler(Looper l){} public boolean postDelayed(Runnable r,long n){return true;}}',
       'android.os.Looper':'class Looper {public static Looper getMainLooper(){return null;}}',
       'android.util.Log':'''class Log { public static String text=""; public static boolean fail;
           public static int i(String tag,String body){assert tag.equals("MuseIdentity");if(fail)throw new RuntimeException();text+=body+"\\n";return 1;} }''',
       'android.content.pm.PackageInfo':'class PackageInfo {public Object[] signatures;public SigningInfo signingInfo;}',
       'android.content.pm.SigningInfo':'''class SigningInfo {public boolean bad; public Object[] getApkContentsSigners(){
           if(bad)throw new RuntimeException("SECRET");return new Object[]{"SECRET"};} }''',
       pkg+'.IdentityCheck': imports+fixture.replace('METHODS',methods).replace('DISPATCH',dispatch)
    }
