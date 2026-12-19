package top.niunaijun.blackbox.fake.service;

import android.app.AppOpsManager;
import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.app.BRAppOpsManager;
import black.android.os.BRServiceManager;
import black.com.android.internal.app.BRIAppOpsServiceStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ContextCompat;


public class IAppOpsManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IAppOpsManagerProxy";
    private static final String SYNC_NOTED_APP_OP_CLASS = "android.app.SyncNotedAppOp";

    public IAppOpsManagerProxy() {
        super(BRServiceManager.get().getService(Context.APP_OPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder call = BRServiceManager.get().getService(Context.APP_OPS_SERVICE);
        return BRIAppOpsServiceStub.get().asInterface(call);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        if (BRAppOpsManager.get(null)._check_mService() != null) {
            AppOpsManager appOpsManager = (AppOpsManager) BlackBoxCore.getContext().getSystemService(Context.APP_OPS_SERVICE);
            try {
                BRAppOpsManager.get(appOpsManager)._set_mService(getProxyInvocation());
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        replaceSystemService(Context.APP_OPS_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (BlackBoxCore.get().isBlackProcess() && args != null) {
            MethodParameterUtils.replaceAllAppPkg(args);
            MethodParameterUtils.replaceAllVirtualUid(args);
            ContextCompat.fixAttributionSourceInArgs(args);
        }
        try {
            return super.invoke(proxy, method, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof SecurityException) {
                Slog.w(TAG, "AppOps invoke: SecurityException in " + method.getName() + ": " + cause.getMessage());
                return createSecurityFallback(method, args);
            }
            throw cause != null ? cause : e;
        } catch (SecurityException e) {
            Slog.w(TAG, "AppOps invoke: SecurityException in " + method.getName() + ": " + e.getMessage());
            return createSecurityFallback(method, args);
        }
    }

    private static Object createSecurityFallback(Method method, Object[] args) {
        Class<?> returnType = method.getReturnType();
        if (returnType == void.class) {
            return null;
        }
        if (returnType == int.class || returnType == Integer.class) {
            return AppOpsManager.MODE_ALLOWED;
        }
        if (returnType == boolean.class || returnType == Boolean.class) {
            return false;
        }
        if (returnType == long.class || returnType == Long.class) {
            return 0L;
        }
        if (SYNC_NOTED_APP_OP_CLASS.equals(returnType.getName())) {
            return createAllowedSyncNotedAppOp(returnType, args);
        }
        return null;
    }

    private static Object createAllowedSyncNotedAppOp(Class<?> syncNotedClass, Object[] args) {
        int opCode = extractOpCode(args);
        try {
            Constructor<?> ctor4 = syncNotedClass.getDeclaredConstructor(
                    int.class, int.class, String.class, String.class);
            ctor4.setAccessible(true);
            return ctor4.newInstance(AppOpsManager.MODE_ALLOWED, opCode, null, BlackBoxCore.getHostPkg());
        } catch (Throwable ignored) {
        }
        try {
            Constructor<?> ctor2 = syncNotedClass.getDeclaredConstructor(int.class, String.class);
            ctor2.setAccessible(true);
            return ctor2.newInstance(opCode, null);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int extractOpCode(Object[] args) {
        if (args == null) {
            return 0;
        }
        for (Object arg : args) {
            if (arg instanceof Integer) {
                int val = (Integer) arg;
                if (val >= 0 && val < 200) {
                    return val;
                }
            }
        }
        return 0;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
