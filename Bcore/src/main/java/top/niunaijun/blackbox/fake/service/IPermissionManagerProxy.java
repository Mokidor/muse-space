package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;

import java.lang.reflect.Method;

import black.android.app.BRActivityThread;
import black.android.os.BRServiceManager;
import black.android.permission.BRIPermissionManagerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ContextCompat;


public class IPermissionManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IPermissionManagerProxy";

    private static final String P = "permissionmgr";

    public IPermissionManagerProxy() {
        super(BRServiceManager.get().getService(P));
    }

    @Override
    protected Object getWho() {
        return BRIPermissionManagerStub.get().asInterface(BRServiceManager.get().getService(P));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("permissionmgr");
        BRActivityThread.getWithException()._set_sPermissionManager(proxyInvocation);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addPermissionAsync", true));
        addMethodHook(new ValueMethodProxy("addPermission", true));
        addMethodHook(new ValueMethodProxy("performDexOpt", true));
        addMethodHook(new ValueMethodProxy("performDexOptIfNeeded", false));
        addMethodHook(new ValueMethodProxy("performDexOptSecondary", true));
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("checkDeviceIdentifierAccess", false));
        addMethodHook(new PkgMethodProxy("shouldShowRequestPermissionRationale"));
        if (BuildCompat.isOreo()) {
            addMethodHook(new ValueMethodProxy("notifyDexLoad", 0));
            addMethodHook(new ValueMethodProxy("notifyPackageUse", 0));
            addMethodHook(new ValueMethodProxy("setInstantAppCookie", false));
            addMethodHook(new ValueMethodProxy("isInstantApp", false));
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String methodName = method.getName();
        if (args != null && (methodName.startsWith("check")
                || methodName.contains("Permission")
                || methodName.equals("shouldShowRequestPermissionRationale"))) {
            String virtualPkg = BActivityThread.getAppPackageName();
            int virtualUserId = BActivityThread.getUserId();
            int hostUserId = BlackBoxCore.getHostUserId();
            int virtualUid = BActivityThread.getBUid();
            int hostUid = BlackBoxCore.getHostUid();

            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof String) {
                    String s = (String) arg;
                    if (s.equals(virtualPkg) || BlackBoxCore.get().isInstalled(s, virtualUserId)) {
                        args[i] = BlackBoxCore.getHostPkg();
                    }
                } else if (arg != null && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                    ContextCompat.fixAttributionSourceState(arg, hostUid);
                } else if (arg instanceof Integer) {
                    int val = (Integer) arg;
                    if (val == virtualUid && virtualUid != hostUid) {
                        args[i] = hostUid;
                    }
                }
            }

            // On Android 14-17, checkPermission(pkg, perm, deviceId, userId) passes virtual userId
            // (e.g. Space 1 -> userId=1) which does not exist in Android, causing PERMISSION_DENIED.
            if ((methodName.equals("checkPermission") || methodName.equals("getPermissionFlags"))
                    && args.length >= 3 && args[args.length - 1] instanceof Integer) {
                int lastInt = (Integer) args[args.length - 1];
                if (lastInt == virtualUserId && lastInt != hostUserId) {
                    args[args.length - 1] = hostUserId;
                }
            }

            // Directly invoke the real system IPermissionManager with rewritten host pkg/uid/userId
            // (never call Context.checkSelfPermission here to avoid recursion).
            return super.invoke(proxy, method, args);
        }
        return super.invoke(proxy, method, args);
    }

    private static String extractPermission(Object[] args) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg instanceof String) {
                String s = (String) arg;
                if (s.contains(".permission.")) {
                    return s;
                }
            }
        }
        return null;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

}
