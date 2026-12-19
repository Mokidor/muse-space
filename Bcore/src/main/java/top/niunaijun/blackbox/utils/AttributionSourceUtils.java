package top.niunaijun.blackbox.utils;

import android.content.AttributionSource;
import android.os.Build;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.utils.compat.ContextCompat;


public class AttributionSourceUtils {
    private static final String TAG = "AttributionSourceUtils";

    public static void fixAttributionSourceInArgs(Object[] args) {
        ContextCompat.fixAttributionSourceInArgs(args);
    }

    public static void fixAttributionSourceUid(Object attributionSource) {
        if (attributionSource == null) {
            return;
        }
        ContextCompat.fixAttributionSourceState(attributionSource, BlackBoxCore.getHostUid());
    }

    public static void fixAttributionSourceInBundle(Object bundle) {
        if (bundle == null) {
            return;
        }
        ContextCompat.fixAttributionSourceInObject(bundle, BlackBoxCore.getHostUid(), 0);
    }

    public static Object createSafeAttributionSource() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                return new AttributionSource.Builder(BlackBoxCore.getHostUid())
                        .setPackageName(BlackBoxCore.getHostPkg())
                        .build();
            }
        } catch (Throwable e) {
            Slog.w(TAG, "Could not build AttributionSource via Builder: " + e.getMessage());
        }
        try {
            Class<?> attributionSourceClass = Class.forName("android.content.AttributionSource");
            java.lang.reflect.Constructor<?> constructor = attributionSourceClass.getDeclaredConstructor(int.class, String.class);
            constructor.setAccessible(true);
            return constructor.newInstance(BlackBoxCore.getHostUid(), BlackBoxCore.getHostPkg());
        } catch (Throwable e) {
            Slog.w(TAG, "Error creating safe AttributionSource: " + e.getMessage());
            return null;
        }
    }

    public static boolean validateAttributionSource(Object attributionSource) {
        if (attributionSource == null) {
            return false;
        }
        ContextCompat.fixAttributionSourceState(attributionSource, BlackBoxCore.getHostUid());
        return true;
    }
}
