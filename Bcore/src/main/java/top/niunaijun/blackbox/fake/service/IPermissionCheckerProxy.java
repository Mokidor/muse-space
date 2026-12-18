package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;
import android.os.IBinder;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

/**
 * Hooks Android 12+ {@code permission_checker} ({@code android.permission.IPermissionChecker})
 * so {@code AttributionSource} carrying virtual package/UID is rewritten to the host package/UID
 * before checking permissions (critical for RECORD_AUDIO / voice calls on Android 14-17).
 */
public class IPermissionCheckerProxy extends BinderInvocationStub {
    public static final String TAG = "IPermissionCheckerProxy";
    private static final String SERVICE_NAME = "permission_checker";

    public IPermissionCheckerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        IBinder binder = BRServiceManager.get().getService(SERVICE_NAME);
        if (binder == null) {
            return null;
        }
        try {
            Class<?> stubClass = Class.forName("android.permission.IPermissionChecker$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable e) {
            Slog.w(TAG, "Failed to obtain IPermissionChecker: " + e.getMessage());
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (args != null) {
            MethodParameterUtils.replaceAllAppPkg(args);
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg != null && "android.content.AttributionSourceState".equals(arg.getClass().getName())) {
                    fixAttributionSourceStateDirect(arg);
                } else if (arg != null && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                    ContextCompat.fixAttributionSourceState(arg, BlackBoxCore.getHostUid());
                }
            }
        }
        try {
            Object res = super.invoke(proxy, method, args);
            if (method.getName().startsWith("check")) {
                Slog.d(TAG, method.getName() + "(" + extractPermission(args) + ") -> " + res);
            }
            return res;
        } catch (SecurityException e) {
            Slog.w(TAG, "SecurityException in " + method.getName() + "(" + extractPermission(args) + "): " + e.getMessage());
            throw e;
        }
    }

    private static void fixAttributionSourceStateDirect(Object state) {
        try {
            black.android.content.AttributionSourceStateContext ctx =
                    black.android.content.BRAttributionSourceState.get(state);
            ctx._set_packageName(BlackBoxCore.getHostPkg());
            ctx._set_uid(BlackBoxCore.getHostUid());
        } catch (Throwable ignored) {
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
