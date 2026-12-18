package top.niunaijun.blackbox.core;

import android.os.Looper;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Slog;


public class CrashHandler implements Thread.UncaughtExceptionHandler {
    private static final String TAG = "CrashHandler";
    private final Thread.UncaughtExceptionHandler mDefaultHandler;

    public static void create() {
        new CrashHandler();
    }

    public CrashHandler() {
        mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(this);
    }

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        // On Android 14-17, virtualized GMS background threads call privileged APIs
        // (e.g. setRenouncedPermissions requiring system-only RENOUNCE_PERMISSIONS) that
        // throw uncaught SecurityException and trap ProxyService in an endless 5s restart loop.
        if (isHarmlessVirtualBackgroundSecurityException(t, e)) {
            Slog.w(TAG, "Suppressed virtual background SecurityException on "
                    + (t != null ? t.getName() : "unknown") + ": " + e.getMessage());
            return;
        }
        if (BlackBoxCore.get().getExceptionHandler() != null) {
            BlackBoxCore.get().getExceptionHandler().uncaughtException(t, e);
        }
        if (mDefaultHandler != null) {
            mDefaultHandler.uncaughtException(t, e);
        }
    }

    private static boolean isHarmlessVirtualBackgroundSecurityException(Thread t, Throwable e) {
        if (t == null || e == null) {
            return false;
        }
        Looper mainLooper = Looper.getMainLooper();
        if (mainLooper != null && t == mainLooper.getThread()) {
            return false;
        }
        String pkg = BActivityThread.getAppPackageName();
        if (!GmsCore.GMS_PKG.equals(pkg) && !GmsCore.GSF_PKG.equals(pkg)) {
            return false;
        }
        Throwable cur = e;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (cur instanceof SecurityException) {
                String msg = cur.getMessage();
                if (msg != null && (msg.contains("RENOUNCE_PERMISSIONS")
                        || msg.contains("BLUETOOTH_CONNECT")
                        || msg.contains("BLUETOOTH_SCAN")
                        || msg.contains("ACCESS_FINE_LOCATION")
                        || msg.contains("ACCESS_COARSE_LOCATION")
                        || msg.contains("WRITE_SECURE_SETTINGS")
                        || msg.contains("READ_PRIVILEGED_PHONE_STATE"))) {
                    return true;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return false;
    }
}
