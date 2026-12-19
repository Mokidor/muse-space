package top.niunaijun.blackbox.core.system.proxy;

import android.util.Log;

import androidx.annotation.Keep;

@Keep
public final class MihomoNative {
    private static final String TAG = "MihomoNative";
    private static volatile boolean sLoaded = false;

    private MihomoNative() {
    }

    public static boolean ensureLoaded() {
        if (sLoaded) {
            return true;
        }
        synchronized (MihomoNative.class) {
            if (sLoaded) {
                return true;
            }
            try {
                System.loadLibrary("mihomo");
                sLoaded = true;
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "Failed to load native library libmihomo.so", t);
                return false;
            }
        }
    }

    public static native String nativeInit(String homeDir);

    public static native String nativeParseNodes(String rawInput);

    public static native String nativeApplyListeners(String listenersJson);

    public static native String nativeTestNodeDelay(String proxyJson, String testUrl, int timeoutMs);
}
