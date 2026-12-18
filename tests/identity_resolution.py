"""Run the container's package manager branches with synthetic users and a stub platform.

No device or real identities. A nonempty reverse lookup need not identify the input UID.
This is a characterization test, not an assertion that the observed guest made these calls.
"""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess

base = Path(__file__).resolve().parents[1] / 'Bcore/src/main/java/top/niunaijun/blackbox'
pm = (base / 'core/system/pm/BPackageManagerService.java').read_text()
proxy = (base / 'fake/service/IPackageManagerProxy.java').read_text()
utils = (base / 'utils/MethodParameterUtils.java').read_text()
process = (base / 'core/system/BProcessManagerService.java').read_text()
assert 'app.buid = BPackageManagerService.get().getAppId(packageName);' in process
assert 'config.buid = buid;' in (base/'core/system/ProcessRecord.java').read_text()

def method(text, prefix, indent=4):
    i = text.index(prefix)
    marker = '\n' + ' '*indent + '}'
    return text[i:text.index(marker, i)+len(marker)]

def hook(name):
    return method(proxy[proxy.index('class '+name+' extends MethodHook'):],
                  'protected Object hook(', 8).replace('protected Object hook(', 'Object '+name+'(')

service_methods = '\n'.join(method(pm, sig) for sig in (
    'public ApplicationInfo getApplicationInfo(', 'public PackageInfo getPackageInfo(',
    'public String[] getPackagesForUid(', 'public int getAppId(', 'public boolean isInstalled('))
checks = r'''
import java.lang.reflect.Method;
import java.util.*;
class Resolution {
    static final String HOST="host.test", GUEST="guest.test", SECOND="other.test";
    static final int HOST_UID=10102, APP_ID=10333;
    static int user;
    static class RemoteException extends Exception {}
    static class ApplicationInfo { }
    static class PackageInfo { }
    static class PackageManager {
        static class NameNotFoundException extends Exception {}
        ApplicationInfo app=new ApplicationInfo();
        PackageInfo pkg=new PackageInfo();
        int flags, calls;
        ApplicationInfo getApplicationInfo(String p,int f)throws NameNotFoundException{
            assert p.equals(HOST);flags=f;calls++;return app;
        }
        PackageInfo getPackageInfo(String p,int f)throws NameNotFoundException{
            assert p.equals(HOST);flags=f;calls++;return pkg;
        }
        public int getPackageUid(String p,long f,int u){return p.equals(HOST)?HOST_UID:-1;}
        public String[] getPackagesForUid(int uid){throw new AssertionError();}
    }
    static class BPackage {String packageName;}
    static class BPackageSettings {
        int appId, userId;
        BPackage pkg=new BPackage();
        BPackageSettings(String name,int id,int u){pkg.packageName=name;appId=id;userId=u;}
        boolean getInstalled(int u){return u==userId;}
        int readUserState(int u){return u;}
    }
    static class PackageManagerCompat {
        static ApplicationInfo generateApplicationInfo(BPackage p,int f,int state,int u){throw new AssertionError();}
        static PackageInfo generatePackageInfo(BPackageSettings p,int f,int state,int u){throw new AssertionError();}
    }
    static class ProcessRecord {String getPackageName(){return GUEST;}}
    static class BProcessManagerService {
        static boolean known;
        static BProcessManagerService get(){return new BProcessManagerService();}
        ProcessRecord findProcessByPid(int pid){return known ? new ProcessRecord(): null;}
    }
    static class Users {boolean exists(int u){return u==0 || u==7;}}
    static class Service {
        Users sUserManager = new Users();
        Map<String,BPackageSettings> mPackages = new HashMap<>();
        int getCallingPid(){return 1;}
        int updateFlags(int f,int u){return f;}
        String[] getPackagesForUid(int uid)throws RemoteException{return getPackagesForUid(uid,user);}
        SERVICE_METHODS
    }
    static class BActivityThread {static int getBUid(){return svc.getAppId(GUEST);}}
    static Service svc=new Service();
    static PackageManager platform=new PackageManager();
    static class BlackBoxCore {
        static Service get(){return svc;}
        static int getHostUid(){return HOST_UID;}
        static int getUserId(){return user;}
        static String getHostPkg(){return HOST;}
        static Service getBPackageManager(){return svc;}
        static PackageManager getPackageManager(){return platform;}
    }
    static class MethodParameterUtils { REPLACE_FIRST }
    enum Op {pkg,app,reverse}
    static class IdentityTrace {
        static int probes;
        static class Call {void done(boolean success,Object value){assert success;}}
        static Call begin(Op op,boolean direct){probes++;return new Call();}
    }
    static class Parent {
        REVERSE_HOOK
        FORWARD_HOOK
        public Object invoke(Object obj,Method method,Object[] args)throws Throwable{
            if(method.getName().equals("getPackageUid"))return GetPackageUid(obj,method,args);
            return GetPackagesForUid(obj,method,args);
        }
    }
    static class Dispatch extends Parent { DISPATCH_METHOD }
    public static void main(String[] args)throws Throwable{
        svc.mPackages.put(GUEST,new BPackageSettings(GUEST,APP_ID,7));
        svc.mPackages.put(SECOND,new BPackageSettings(SECOND,APP_ID,0));
        user=7;
        for(int f:new int[]{0,0x40,0x08000000,0x08000040}){
            assert svc.getPackageInfo(HOST,f,user)==platform.pkg && platform.flags==f;
            assert svc.getApplicationInfo(HOST,f,user)==platform.app && platform.flags==f;
        }
        assert svc.getPackageInfo(HOST,0,42)==null && svc.getApplicationInfo(HOST,0,42)==null;
        assert platform.calls==8;
        var d=new Dispatch();
        var uid=PackageManager.class.getMethod("getPackageUid",String.class,long.class,int.class);
        var rev=PackageManager.class.getMethod("getPackagesForUid",int.class);
        assert (int)d.invoke(platform,uid,new Object[]{HOST,0L,0})==HOST_UID;
        assert (int)d.invoke(platform,uid,new Object[]{GUEST,0L,0})==HOST_UID;
        assert IdentityTrace.probes==0;
        var result=(String[])d.invoke(platform,rev,new Object[]{HOST_UID});
        assert IdentityTrace.probes==1 && Arrays.equals(result,new String[]{GUEST});
        assert Arrays.equals(svc.getPackagesForUid(APP_ID,0),new String[]{SECOND});
        assert svc.getPackagesForUid(APP_ID,42).length==0;
        assert svc.getPackagesForUid(19999,7).length==0;
        BProcessManagerService.known=true;
        assert Arrays.equals(svc.getPackagesForUid(19999,7),new String[]{GUEST});
        assert svc.getPackagesForUid(19999,42).length==0;
        System.out.println("PASS host platform delegation and flags, missing user, separate virtual users");
        System.out.println("PASS UID lookup unobserved, reverse observed, host/guest asymmetry, caller fallback");
    }
}'''
for key,value in {
    'SERVICE_METHODS':service_methods,
    'REPLACE_FIRST':method(utils,'public static String replaceFirstAppPkg('),
    'REVERSE_HOOK':hook('GetPackagesForUid'),
    'FORWARD_HOOK':hook('GetPackageUid'),
    'DISPATCH_METHOD':method(proxy,'public Object invoke(')
}.items():
    checks=checks.replace(key,value)
with TemporaryDirectory() as directory:
    path=Path(directory)/'Resolution.java'
    path.write_text(checks)
    subprocess.run(['java','com.sun.tools.javac.Main','-d',directory,path],check=True)
    subprocess.run(['java','-ea','-cp',directory,'Resolution'],check=True)
