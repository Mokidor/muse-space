package top.niunaijun.blackbox.utils;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.Person;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.widget.RemoteViews;

import java.lang.reflect.Field;
import java.util.ArrayList;

import black.android.app.BRNotificationM;
import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Sanitizes virtual app icons and RemoteViews inside {@link Notification} objects so Android's
 * NotificationManagerService / SystemUI can safely render them under the host package without
 * cross-package resource lookup failures or Binder size blowups.
 */
@SuppressLint("NewApi")
public final class NotificationIconHelper {
    private static final String TAG = "NotificationIconHelper";
    private static final int MAX_SMALL_ICON_PX = 96;
    private static final int MAX_LARGE_ICON_PX = 192;

    private NotificationIconHelper() {
    }

    /**
     * Runs in the virtual app client process before IPC to BNotificationManagerService, where the
     * full virtual {@link Context} (including split APKs) can load foreign {@code TYPE_RESOURCE}
     * and {@code TYPE_URI} icons and rasterize them into portable {@link Icon#createWithBitmap}.
     */
    public static void sanitizeInClient(Context appContext, Notification notification) {
        if (notification == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        Context ctx = appContext != null ? appContext : BlackBoxCore.getContext();
        if (ctx == null) {
            return;
        }
        String hostPkg = BlackBoxCore.getHostPkg();

        // 1. Small icon (mandatory on Android M+)
        try {
            Icon smallIcon = notification.getSmallIcon();
            Icon fixedSmall = toPortableIcon(ctx, hostPkg, smallIcon, MAX_SMALL_ICON_PX, true);
            if (fixedSmall != null && fixedSmall != smallIcon) {
                setNotificationSmallIcon(notification, fixedSmall);
            }
            notification.icon = getHostFallbackIconRes();
        } catch (Throwable t) {
            Slog.w(TAG, "sanitizeInClient: small icon error: " + t.getMessage());
        }

        // 2. Large icon
        try {
            Icon largeIcon = notification.getLargeIcon();
            if (largeIcon != null) {
                Icon fixedLarge = toPortableIcon(ctx, hostPkg, largeIcon, MAX_LARGE_ICON_PX, false);
                if (fixedLarge != largeIcon) {
                    setNotificationLargeIcon(notification, fixedLarge);
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "sanitizeInClient: large icon error: " + t.getMessage());
        }

        // 3. Action icons (e.g. CallStyle answer/decline, MessagingStyle reply)
        try {
            if (notification.actions != null) {
                for (Notification.Action action : notification.actions) {
                    if (action == null) continue;
                    Icon actionIcon = action.getIcon();
                    if (actionIcon != null) {
                        Icon fixedActionIcon = toPortableIcon(ctx, hostPkg, actionIcon, MAX_SMALL_ICON_PX, false);
                        if (fixedActionIcon != actionIcon) {
                            setObjectField(action, "mIcon", fixedActionIcon);
                        }
                    }
                    if (action.icon != 0) {
                        action.icon = 0;
                    }
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "sanitizeInClient: action icon error: " + t.getMessage());
        }

        // 4. BubbleMetadata icon (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                Notification.BubbleMetadata bubble = notification.getBubbleMetadata();
                if (bubble != null) {
                    Icon bubbleIcon = bubble.getIcon();
                    if (bubbleIcon != null) {
                        Icon fixedBubble = toPortableIcon(ctx, hostPkg, bubbleIcon, MAX_LARGE_ICON_PX, false);
                        if (fixedBubble != null && fixedBubble != bubbleIcon) {
                            setObjectField(bubble, "mIcon", fixedBubble);
                        }
                    }
                }
            } catch (Throwable t) {
                Slog.w(TAG, "sanitizeInClient: bubble icon error: " + t.getMessage());
            }
        }

        // 5. Extras: EXTRA_LARGE_ICON, EXTRA_LARGE_ICON_BIG, EXTRA_PICTURE_ICON, Person icons
        try {
            Bundle extras = notification.extras;
            if (extras != null) {
                sanitizeExtraIcon(ctx, hostPkg, extras, Notification.EXTRA_LARGE_ICON);
                sanitizeExtraIcon(ctx, hostPkg, extras, Notification.EXTRA_LARGE_ICON_BIG);
                sanitizeExtraIcon(ctx, hostPkg, extras, "android.pictureIcon");

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    sanitizeExtraPerson(ctx, hostPkg, extras, "android.callPerson");
                    sanitizeExtraPerson(ctx, hostPkg, extras, "android.messagingPerson");
                    sanitizeExtraPersonList(ctx, hostPkg, extras, "android.people.list");
                    sanitizeMessageBundles(ctx, hostPkg, extras, Notification.EXTRA_MESSAGES);
                    sanitizeMessageBundles(ctx, hostPkg, extras, "android.messages.historic");
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "sanitizeInClient: extras icon error: " + t.getMessage());
        }
    }

    /**
     * Final defensive sanitization in the :black server process right before calling the real
     * {@link android.app.NotificationManager#notify}. Ensures mSmallIcon is valid under hostPkg
     * and strips foreign unresolvable icons / RemoteViews so SystemUI never drops the notification.
     */
    public static void sanitizeInServer(Notification notification, String virtualPkg) {
        if (notification == null) {
            return;
        }
        String hostPkg = BlackBoxCore.getHostPkg();
        int fallbackRes = getHostFallbackIconRes();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Icon smallIcon = notification.getSmallIcon();
                if (smallIcon == null || isForeignResourceIcon(smallIcon, hostPkg)) {
                    Icon replacement = Icon.createWithResource(hostPkg, fallbackRes);
                    setNotificationSmallIcon(notification, replacement);
                }
            } catch (Throwable t) {
                Slog.w(TAG, "sanitizeInServer: failed to fix small icon: " + t.getMessage());
            }

            try {
                Icon largeIcon = notification.getLargeIcon();
                if (largeIcon != null && isForeignResourceIcon(largeIcon, hostPkg)) {
                    setNotificationLargeIcon(notification, null);
                }
            } catch (Throwable t) {
                Slog.w(TAG, "sanitizeInServer: failed to check large icon: " + t.getMessage());
            }

            try {
                if (notification.actions != null) {
                    for (Notification.Action action : notification.actions) {
                        if (action == null) continue;
                        Icon actionIcon = action.getIcon();
                        if (actionIcon != null && isForeignResourceIcon(actionIcon, hostPkg)) {
                            setObjectField(action, "mIcon", null);
                        }
                        if (action.icon != 0) {
                            action.icon = 0;
                        }
                    }
                }
            } catch (Throwable t) {
                Slog.w(TAG, "sanitizeInServer: failed to check action icons: " + t.getMessage());
            }
        }
        notification.icon = fallbackRes;

        // Strip RemoteViews referencing virtual packages that are not identically installed on host,
        // so SystemUI falls back to standard title/text rendering instead of failing inflation.
        sanitizeRemoteViewsInServer(notification, hostPkg);
    }

    private static void sanitizeRemoteViewsInServer(Notification notification, String hostPkg) {
        try {
            if (isUnresolvableRemoteViews(notification.contentView, hostPkg)) {
                notification.contentView = null;
            }
            if (isUnresolvableRemoteViews(notification.bigContentView, hostPkg)) {
                notification.bigContentView = null;
            }
            if (isUnresolvableRemoteViews(notification.headsUpContentView, hostPkg)) {
                notification.headsUpContentView = null;
            }
            if (isUnresolvableRemoteViews(notification.tickerView, hostPkg)) {
                notification.tickerView = null;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "sanitizeRemoteViewsInServer error: " + t.getMessage());
        }
    }

    private static boolean isUnresolvableRemoteViews(RemoteViews views, String hostPkg) {
        if (views == null) {
            return false;
        }
        try {
            String rvPkg = views.getPackage();
            if (rvPkg == null || rvPkg.isEmpty() || hostPkg.equals(rvPkg) || "android".equals(rvPkg)) {
                return false;
            }
            Object appObj = getObjectField(views, "mApplication");
            if (!(appObj instanceof ApplicationInfo)) {
                return true;
            }
            ApplicationInfo rvApp = (ApplicationInfo) appObj;
            String rvSourceDir = rvApp.sourceDir;
            if (rvSourceDir == null || rvSourceDir.isEmpty()) {
                return true;
            }
            // Any APK stored inside virtual storage or host dataDir cannot be resolved by SystemUI.
            try {
                String virtualRoot = top.niunaijun.blackbox.core.env.BEnvironment.getVirtualRoot().getAbsolutePath();
                if (rvSourceDir.startsWith(virtualRoot)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            Context hostCtx = BlackBoxCore.getContext();
            if (hostCtx != null && hostCtx.getApplicationInfo() != null) {
                String hostDataDir = hostCtx.getApplicationInfo().dataDir;
                if (hostDataDir != null && !hostDataDir.isEmpty() && rvSourceDir.startsWith(hostDataDir)) {
                    return true;
                }
            }
            if (rvSourceDir.contains("/" + hostPkg + "/")) {
                return true;
            }
            // Query the unwrapped real system IPackageManager (never IPackageManagerProxy) to verify
            // whether the exact same APK is installed on the host OS.
            ApplicationInfo realHostTarget = getUnwrappedHostApplicationInfo(rvPkg);
            return realHostTarget == null
                    || realHostTarget.sourceDir == null
                    || !realHostTarget.sourceDir.equals(rvSourceDir);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static ApplicationInfo getUnwrappedHostApplicationInfo(String packageName) {
        try {
            Object rawPm = null;
            android.os.IInterface hookedPm = black.android.app.BRActivityThread.get().sPackageManager();
            if (hookedPm != null) {
                if (java.lang.reflect.Proxy.isProxyClass(hookedPm.getClass())) {
                    java.lang.reflect.InvocationHandler handler =
                            java.lang.reflect.Proxy.getInvocationHandler(hookedPm);
                    rawPm = getObjectField(handler, "mBase");
                } else {
                    rawPm = hookedPm;
                }
            }
            if (rawPm == null) {
                return null;
            }
            int hostUserId = BlackBoxCore.getHostUserId();
            Class<?> ipmInterface = Class.forName("android.content.pm.IPackageManager");
            for (java.lang.reflect.Method m : ipmInterface.getMethods()) {
                if (!"getApplicationInfo".equals(m.getName())) {
                    continue;
                }
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 3 && params[0] == String.class && params[2] == int.class) {
                    m.setAccessible(true);
                    if (params[1] == long.class) {
                        return (ApplicationInfo) m.invoke(rawPm, packageName, 0L, hostUserId);
                    } else if (params[1] == int.class) {
                        return (ApplicationInfo) m.invoke(rawPm, packageName, 0, hostUserId);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void sanitizeExtraIcon(Context ctx, String hostPkg, Bundle extras, String key) {
        try {
            if (!extras.containsKey(key)) return;
            Object val = extras.get(key);
            if (val instanceof Icon) {
                Icon orig = (Icon) val;
                Icon fixed = toPortableIcon(ctx, hostPkg, orig, MAX_LARGE_ICON_PX, false);
                if (fixed != orig) {
                    if (fixed != null) {
                        extras.putParcelable(key, fixed);
                    } else {
                        extras.remove(key);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeExtraPerson(Context ctx, String hostPkg, Bundle extras, String key) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            if (!extras.containsKey(key)) return;
            Object val = extras.get(key);
            if (val instanceof Person) {
                sanitizePersonIcon(ctx, hostPkg, (Person) val);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeExtraPersonList(Context ctx, String hostPkg, Bundle extras, String key) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            if (!extras.containsKey(key)) return;
            ArrayList<Parcelable> list = extras.getParcelableArrayList(key);
            if (list != null) {
                for (Parcelable item : list) {
                    if (item instanceof Person) {
                        sanitizePersonIcon(ctx, hostPkg, (Person) item);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeMessageBundles(Context ctx, String hostPkg, Bundle extras, String key) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            if (!extras.containsKey(key)) return;
            Parcelable[] messages = extras.getParcelableArray(key);
            if (messages == null) return;
            for (Parcelable p : messages) {
                if (p instanceof Bundle) {
                    sanitizeExtraPerson(ctx, hostPkg, (Bundle) p, "sender_person");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizePersonIcon(Context ctx, String hostPkg, Person person) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || person == null) return;
        try {
            Icon icon = person.getIcon();
            if (icon == null) return;
            Icon fixed = toPortableIcon(ctx, hostPkg, icon, MAX_LARGE_ICON_PX, false);
            if (fixed != icon) {
                setObjectField(person, "mIcon", fixed);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Icon toPortableIcon(Context ctx, String hostPkg, Icon icon, int maxDimPx, boolean fallbackToHost) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return icon;
        }
        if (icon == null) {
            return fallbackToHost ? Icon.createWithResource(hostPkg, getHostFallbackIconRes()) : null;
        }
        try {
            int type = icon.getType();
            if (type == Icon.TYPE_BITMAP || type == Icon.TYPE_DATA) {
                return icon;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == Icon.TYPE_ADAPTIVE_BITMAP) {
                return icon;
            }
            if (type == Icon.TYPE_RESOURCE) {
                String resPkg = icon.getResPackage();
                if (hostPkg.equals(resPkg) || "android".equals(resPkg)) {
                    return icon;
                }
                Bitmap bmp = rasterizeIcon(ctx, icon, maxDimPx);
                if (bmp != null) {
                    return Icon.createWithBitmap(bmp);
                }
                return fallbackToHost ? Icon.createWithResource(hostPkg, getHostFallbackIconRes()) : null;
            }
            // TYPE_URI (4) or TYPE_URI_ADAPTIVE_BITMAP (6): try rasterizing so SystemUI needs no URI grant.
            if (type == Icon.TYPE_URI || (Build.VERSION.SDK_INT >= 30 && type == 6)) {
                Bitmap bmp = rasterizeIcon(ctx, icon, maxDimPx);
                if (bmp != null) {
                    return Icon.createWithBitmap(bmp);
                }
                return fallbackToHost ? Icon.createWithResource(hostPkg, getHostFallbackIconRes()) : icon;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "toPortableIcon failed: " + t.getMessage());
            if (fallbackToHost) {
                return Icon.createWithResource(hostPkg, getHostFallbackIconRes());
            }
        }
        return icon;
    }

    private static Bitmap rasterizeIcon(Context ctx, Icon icon, int maxDimPx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || ctx == null || icon == null) {
            return null;
        }
        try {
            Drawable d = icon.loadDrawable(ctx);
            if (d == null) {
                return null;
            }
            if (d instanceof BitmapDrawable) {
                Bitmap src = ((BitmapDrawable) d).getBitmap();
                if (src != null && !src.isRecycled()) {
                    return scaleDownIfNeeded(src, maxDimPx);
                }
            }
            int w = d.getIntrinsicWidth();
            int h = d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) {
                w = maxDimPx;
                h = maxDimPx;
            }
            if (w > maxDimPx || h > maxDimPx) {
                float scale = Math.min((float) maxDimPx / w, (float) maxDimPx / h);
                w = Math.max(1, Math.round(w * scale));
                h = Math.max(1, Math.round(h * scale));
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, w, h);
            d.draw(canvas);
            return bmp;
        } catch (Throwable t) {
            Slog.w(TAG, "rasterizeIcon failed: " + t.getMessage());
            return null;
        }
    }

    private static Bitmap scaleDownIfNeeded(Bitmap src, int maxDimPx) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) {
            return src;
        }
        if (w <= maxDimPx && h <= maxDimPx) {
            return src;
        }
        float scale = Math.min((float) maxDimPx / w, (float) maxDimPx / h);
        int nw = Math.max(1, Math.round(w * scale));
        int nh = Math.max(1, Math.round(h * scale));
        return Bitmap.createScaledBitmap(src, nw, nh, true);
    }

    private static boolean isForeignResourceIcon(Icon icon, String hostPkg) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || icon == null) {
            return false;
        }
        if (icon.getType() != Icon.TYPE_RESOURCE) {
            return false;
        }
        String resPkg = icon.getResPackage();
        return !hostPkg.equals(resPkg) && !"android".equals(resPkg);
    }

    public static int getHostFallbackIconRes() {
        try {
            Context hostCtx = BlackBoxCore.getContext();
            if (hostCtx != null && hostCtx.getApplicationInfo() != null && hostCtx.getApplicationInfo().icon != 0) {
                return hostCtx.getApplicationInfo().icon;
            }
        } catch (Throwable ignored) {
        }
        return android.R.drawable.ic_dialog_info;
    }

    private static void setNotificationSmallIcon(Notification notification, Icon icon) {
        try {
            if (BRNotificationM.get(notification)._check_mSmallIcon() != null) {
                BRNotificationM.get(notification)._set_mSmallIcon(icon);
                return;
            }
        } catch (Throwable ignored) {
        }
        setObjectField(notification, "mSmallIcon", icon);
    }

    private static void setNotificationLargeIcon(Notification notification, Icon icon) {
        try {
            if (BRNotificationM.get(notification)._check_mLargeIcon() != null) {
                BRNotificationM.get(notification)._set_mLargeIcon(icon);
                return;
            }
        } catch (Throwable ignored) {
        }
        setObjectField(notification, "mLargeIcon", icon);
    }

    private static void setObjectField(Object target, String fieldName, Object value) {
        Class<?> cls = target.getClass();
        while (cls != null && cls != Object.class) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            } catch (Throwable t) {
                Slog.w(TAG, "setObjectField(" + fieldName + ") failed: " + t.getMessage());
                return;
            }
        }
    }

    private static Object getObjectField(Object target, String fieldName) {
        Class<?> cls = target.getClass();
        while (cls != null && cls != Object.class) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
