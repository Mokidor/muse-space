package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import black.android.os.BRServiceManager;
import black.com.android.internal.telecom.BRITelecomServiceStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ContextCompat;


public class ITelecomServiceProxy extends BinderInvocationStub {
    public static final String TAG = "ITelecomServiceProxy";

    public ITelecomServiceProxy() {
        super(BRServiceManager.get().getService(Context.TELECOM_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder binder = BRServiceManager.get().getService(Context.TELECOM_SERVICE);
        if (binder == null) {
            return null;
        }
        try {
            Object iface = BRITelecomServiceStub.get().asInterface(binder);
            if (iface != null) {
                return iface;
            }
            Class<?> stubClass = Class.forName("com.android.internal.telecom.ITelecomService$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable e) {
            Slog.w(TAG, "Failed to obtain ITelecomService: " + e.getMessage());
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.TELECOM_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (BlackBoxCore.get().isBlackProcess() && args != null) {
            MethodParameterUtils.replaceAllAppPkg(args);
            ContextCompat.fixAttributionSourceInArgs(args);
            MethodParameterUtils.replaceAllVirtualUid(args);
        }
        try {
            return super.invoke(proxy, method, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof SecurityException) {
                Slog.w(TAG, "SecurityException in " + method.getName() + ": " + cause.getMessage());
                return safeDefault(method.getReturnType());
            }
            throw cause != null ? cause : e;
        } catch (SecurityException e) {
            Slog.w(TAG, "SecurityException in " + method.getName() + ": " + e.getMessage());
            return safeDefault(method.getReturnType());
        }
    }

    private static Object safeDefault(Class<?> returnType) {
        if (returnType == boolean.class || returnType == Boolean.class) {
            return false;
        }
        if (returnType == int.class || returnType == Integer.class) {
            return 0;
        }
        if (returnType == long.class || returnType == Long.class) {
            return 0L;
        }
        if (returnType == float.class || returnType == Float.class) {
            return 0f;
        }
        if (returnType == double.class || returnType == Double.class) {
            return 0d;
        }
        if (returnType == byte.class || returnType == Byte.class) {
            return (byte) 0;
        }
        if (returnType == short.class || returnType == Short.class) {
            return (short) 0;
        }
        if (returnType == char.class || returnType == Character.class) {
            return '\0';
        }
        if (List.class.isAssignableFrom(returnType)) {
            return Collections.emptyList();
        }
        return null;
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
