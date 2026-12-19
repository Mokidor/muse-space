package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.media.BRAudioManager;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ContextCompat;


public class AudioPermissionProxy extends BinderInvocationStub {
    public static final String TAG = "AudioPermissionProxy";

    public AudioPermissionProxy() {
        super(BRServiceManager.get().getService(Context.AUDIO_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder binder = BRServiceManager.get().getService(Context.AUDIO_SERVICE);
        if (binder == null) {
            Slog.e(TAG, "Failed to get audio service binder");
            return null;
        }
        try {
            Class<?> stubClass = Class.forName("android.media.IAudioService$Stub");
            Method asInterfaceMethod = stubClass.getMethod("asInterface", IBinder.class);
            Object iface = asInterfaceMethod.invoke(null, binder);
            if (iface != null) {
                Slog.d(TAG, "Successfully obtained IAudioService interface");
                return iface;
            }
            Slog.e(TAG, "Reflection succeeded but returned null interface");
            return null;
        } catch (Exception e) {
            Slog.e(TAG, "Failed to get IAudioService interface", e);
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.AUDIO_SERVICE);
        try {
            if (BRAudioManager.get()._check_sService() != null) {
                BRAudioManager.get()._set_sService(proxyInvocation);
            }
        } catch (Throwable e) {
            Slog.w(TAG, "Failed to update AudioManager.sService: " + e.getMessage());
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String methodName = method.getName();
        if (BlackBoxCore.get().isBlackProcess() && args != null) {
            MethodParameterUtils.replaceAllAppPkg(args);
            ContextCompat.fixAttributionSourceInArgs(args);
            MethodParameterUtils.replaceAllVirtualUid(args);
            fixUserIdIfNeeded(methodName, args);
        }
        try {
            return super.invoke(proxy, method, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            throw cause != null ? cause : e;
        }
    }

    private static void fixUserIdIfNeeded(String methodName, Object[] args) {
        int virtualUserId = BActivityThread.getUserId();
        int hostUserId = BlackBoxCore.getHostUserId();
        if (virtualUserId == hostUserId) {
            return;
        }
        if ("setMicrophoneMute".equals(methodName)) {
            if (args.length >= 3 && args[2] instanceof Integer && ((Integer) args[2]) == virtualUserId) {
                args[2] = hostUserId;
            }
            return;
        }
        if (methodName.endsWith("ForUser") || methodName.endsWith("AsUser")) {
            for (int i = args.length - 1; i >= 0; i--) {
                if (args[i] instanceof Integer) {
                    if (((Integer) args[i]) == virtualUserId) {
                        args[i] = hostUserId;
                    }
                    break;
                }
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
