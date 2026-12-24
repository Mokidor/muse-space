package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;

import java.lang.reflect.Method;

import black.android.app.BRActivityThread;
import black.android.os.BRServiceManager;
import black.android.permission.BRIPermissionManagerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;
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

    // Firebase asks about Play services itself. Mapping that package to
    // the container changes the subject of the permission check. Only for
    // this exact query, verify the installed provider and ask Android as-is.
    static boolean providerQuery(String caller, String target, String permission) {
        return "com.facebook.aura".equals(caller) && "com.google.android.gms".equals(target) &&
                "com.google.android.c2dm.permission.SEND".equals(permission);
    }

    static boolean verifiedProvider(int user) {
        try {
            if (BlackBoxCore.getBPackageManager().getServiceWithFallback().matchesPushProvider(user))
                return true;
        } catch (Exception | LinkageError ignored) { }
        NotificationChecks.client(Client.registration_provider_unverified);
        return false;
    }

    static Object permissionResult(Object result) {
        NotificationChecks.client(Integer.valueOf(PackageManager.PERMISSION_GRANTED).equals(result)
                ? Client.registration_permission_ok : Client.registration_permission_denied);
        return result;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String methodName = method.getName();
        if (args != null && (methodName.startsWith("check")
                || methodName.contains("Permission")
                || methodName.contains("AttributionSource")
                || methodName.equals("shouldShowRequestPermissionRationale"))) {
            String virtualPkg = BActivityThread.getAppPackageName();
            String hostPkg = BlackBoxCore.getHostPkg();
            int virtualUserId = BActivityThread.getUserId();
            int hostUserId = BlackBoxCore.getHostUserId();
            if ("checkPermission".equals(methodName) && args.length >= 3 &&
                    args[0] instanceof String && args[1] instanceof String &&
                    providerQuery(virtualPkg,(String)args[0],(String)args[1]) &&
                    args[args.length-1] instanceof Integer) {
                int requested = (Integer)args[args.length-1];
                if (requested == virtualUserId || requested == hostUserId) {
                    if (!verifiedProvider(virtualUserId)) return PackageManager.PERMISSION_DENIED;
                    Object[] query = args.clone();
                    query[query.length-1] = hostUserId;
                    return permissionResult(super.invoke(proxy,method,query));
                }
            }
            int virtualUid = BActivityThread.getBUid();
            int hostUid = BlackBoxCore.getHostUid();

            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof String) {
                    String s = (String) arg;
                    if (!s.equals(hostPkg)
                            && (s.equals(virtualPkg) || BlackBoxCore.get().isInstalled(s, virtualUserId))) {
                        args[i] = hostPkg;
                    }
                } else if (arg instanceof Integer) {
                    int val = (Integer) arg;
                    if (MethodParameterUtils.isVirtualUid(val)) {
                        args[i] = hostUid;
                    }
                }
            }

            ContextCompat.fixAttributionSourceInArgs(args);

            // On Android 14-17, permission APIs pass virtual userId (e.g. Space 1 -> userId=1)
            // which does not exist in Android, causing PERMISSION_DENIED or SecurityException.
            if ((methodName.equals("checkPermission")
                    || methodName.equals("checkUidPermission")
                    || methodName.equals("getPermissionFlags")
                    || methodName.equals("shouldShowRequestPermissionRationale")
                    || methodName.equals("isPermissionRevokedByPolicy"))
                    && args.length >= 2 && args[args.length - 1] instanceof Integer) {
                int lastInt = (Integer) args[args.length - 1];
                if (lastInt == virtualUserId && lastInt != hostUserId) {
                    args[args.length - 1] = hostUserId;
                }
            }
        }
        try {
            // Directly invoke the real system IPermissionManager with rewritten host pkg/uid/userId
            // (never call Context.checkSelfPermission here to avoid recursion).
            return super.invoke(proxy, method, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            throw cause != null ? cause : e;
        }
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
