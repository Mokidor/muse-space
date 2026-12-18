package top.niunaijun.blackbox.fake.service;

import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.SpacePin;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

import black.android.content.pm.BRIShortcutServiceStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class IShortcutManagerProxy extends BinderInvocationStub {

    public IShortcutManagerProxy() {
        super(BRServiceManager.get().getService(Context.SHORTCUT_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIShortcutServiceStub.get().asInterface(BRServiceManager.get().getService(Context.SHORTCUT_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.SHORTCUT_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getShortcuts"));
        addMethodHook(new PkgMethodProxy("disableShortcuts"));
        addMethodHook(new PkgMethodProxy("enableShortcuts"));
        addMethodHook(new PkgMethodProxy("getRemainingCallCount"));
        addMethodHook(new PkgMethodProxy("getRateLimitResetTime"));
        addMethodHook(new PkgMethodProxy("getIconMaxDimensions"));
        addMethodHook(new PkgMethodProxy("getMaxShortcutCountPerActivity"));
        addMethodHook(new PkgMethodProxy("reportShortcutUsed"));
        addMethodHook(new PkgMethodProxy("onApplicationActive"));
        addMethodHook(new PkgMethodProxy("hasShortcutHostPermission"));
        addMethodHook(new PkgMethodProxy("removeAllDynamicShortcuts"));
        addMethodHook(new PkgMethodProxy("removeDynamicShortcuts"));
        addMethodHook(new PkgMethodProxy("removeLongLivedShortcuts"));
        addMethodHook(new PkgMethodProxy("getManifestShortcuts"){
            @Override
            protected Object hook(Object who, Method method, Object[] args) throws Throwable {
                return ParceledListSliceCompat.create(new ArrayList<ShortcutInfo>());
            }
        });
    }

    @ProxyMethod("requestPinShortcut")
    public static class RequestPinShortcut extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return forwardPinShortcut(who, method, args);
        }
    }

    @ProxyMethod("requestPinShortcutAsDisplay")
    public static class RequestPinShortcutAsDisplay extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return forwardPinShortcut(who, method, args);
        }
    }

    @ProxyMethod("updateShortcuts")
    public static class UpdateShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || args == null) {
                return true;
            }
            try {
                for (int i = 0; i < args.length; i++) {
                    Object arg = args[i];
                    if (arg != null && arg.getClass().getName().endsWith("ParceledListSlice")) {
                        Method getList = arg.getClass().getMethod("getList");
                        java.util.List<?> origList = (java.util.List<?>) getList.invoke(arg);
                        java.util.List<ShortcutInfo> rewritten = new ArrayList<>();
                        if (origList != null) {
                            for (Object item : origList) {
                                if (item instanceof ShortcutInfo) {
                                    rewritten.add(rewriteShortcutInfo((ShortcutInfo) item, true));
                                }
                            }
                        }
                        args[i] = ParceledListSliceCompat.create(rewritten);
                    }
                }
                if (args.length > 0 && args[0] instanceof String) {
                    args[0] = BlackBoxCore.getHostPkg();
                }
                return method.invoke(who, args);
            } catch (Throwable e) {
                Slog.w("IShortcutManagerProxy", "updateShortcuts failed");
                return false;
            }
        }
    }

    private static ShortcutInfo rewriteShortcutInfo(ShortcutInfo orig, boolean update) {
        Context hostCtx = BlackBoxCore.getContext();
        Context appCtx = BActivityThread.getApplication();
        int bUserId = BActivityThread.getUserId();
        String appPkg = BActivityThread.getAppPackageName();
        if (appPkg == null || appPkg.isEmpty()) {
            appPkg = orig.getPackage();
        }

        String shortcutId = "b_" + bUserId + "_" + appPkg + "_" + orig.getId();
        ShortcutInfo.Builder builder = new ShortcutInfo.Builder(hostCtx, shortcutId);
        CharSequence shortLabel = orig.getShortLabel();
        if (shortLabel != null && shortLabel.length() > 0) {
            builder.setShortLabel(shortLabel);
        } else if (!update) {
            builder.setShortLabel(appPkg);
        }

        // updateShortcuts is a patch: an avatar-only update must leave the pinned route intact.
        Intent target = orig.getIntent();
        SpaceTrace.event(appPkg, bUserId, update ? "update" : "pin", target);
        if (target != null) {
            Intent launchIntent = new Intent(Intent.ACTION_MAIN);
            launchIntent.setClassName(BlackBoxCore.getHostPkg(),
                    "top.niunaijun.blackboxa.view.main.ShortcutActivity");
            launchIntent.putExtra("pkg", appPkg);
            launchIntent.putExtra("userId", bUserId);
            launchIntent.putExtra("target_intent_uri", target.toUri(Intent.URI_INTENT_SCHEME));
            if (Build.VERSION.SDK_INT >= 29 && SpaceTrace.shortcuts()
                    && SpacePin.MUSE.equals(BActivityThread.getAppPackageName())
                    && (target.getPackage() == null || SpacePin.MUSE.equals(target.getPackage()))
                    && (target.getComponent() == null || SpacePin.MUSE.equals(target.getComponent().getPackageName()))
                    && target.getSelector() == null
                    && SpacePin.accepts(appPkg, target.getAction(), target.getDataString())) {
                // Both pin APIs and full updates take this branch. The existing
                // system ID, Muse artwork, labels and exact Intent payload stay.
                try {
                    String key = SpacePin.key(bUserId, SpacePin.owner(bUserId,true),
                            shortcutId, target.getDataString());
                    launchIntent.setClassName(BlackBoxCore.getHostPkg(),
                            "top.niunaijun.blackboxa.view.main.DualEntryActivity");
                    launchIntent.setAction(key);
                    top.niunaijun.blackbox.PinCapture.decorate(hostCtx,launchIntent,shortcutId,bUserId,update);
                    launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                            | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                } catch (Exception unavailable) {
                    throw new IllegalStateException("Space shortcut identity unavailable");
                }
            }
            builder.setIntent(launchIntent);
        }
        Slog.d("IShortcutManagerProxy", (update ? "update" : "pin") + " user=" + bUserId
                + " target=" + (target != null) + " data=" + (target != null && target.getData() != null)
                + " extras=" + (target != null && target.getExtras() != null));
        CharSequence longLabel = orig.getLongLabel();
        if (longLabel != null && longLabel.length() > 0) {
            builder.setLongLabel(longLabel);
        }

        Icon resolvedIcon = extractPortableIcon(orig, appCtx != null ? appCtx : hostCtx);
        if (resolvedIcon != null) {
            builder.setIcon(resolvedIcon);
        }
        return builder.build();
    }

    private static Object forwardPinShortcut(Object who, Method method, Object[] args) throws Throwable {
        final String TAG = "IShortcutManagerProxy";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || args == null) {
            return true;
        }
        try {
            int shortcutIndex = -1;
            int intentSenderIndex = -1;
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof ShortcutInfo) {
                    shortcutIndex = i;
                } else if (args[i] instanceof IntentSender) {
                    intentSenderIndex = i;
                }
            }
            if (shortcutIndex < 0) {
                return method.invoke(who, args);
            }

            ShortcutInfo orig = (ShortcutInfo) args[shortcutIndex];
            ShortcutInfo rewritten = rewriteShortcutInfo(orig, false);
            args[shortcutIndex] = rewritten;
            if (args.length > 0 && args[0] instanceof String) {
                args[0] = BlackBoxCore.getHostPkg();
            }

            Slog.d(TAG, "Forwarding " + method.getName());
            try {
                return method.invoke(who, args);
            } catch (Throwable firstErr) {
                if (intentSenderIndex >= 0 && args[intentSenderIndex] != null) {
                    Slog.w(TAG, "Retrying " + method.getName() + " without IntentSender");
                    args[intentSenderIndex] = null;
                    return method.invoke(who, args);
                }
                throw firstErr;
            }
        } catch (Throwable e) {
            Slog.w(TAG, "Pin not accepted");
            return false;
        }
    }

    private static Icon extractPortableIcon(ShortcutInfo orig, Context ctx) {
        Icon icon = null;
        try {
            Method getIcon = ShortcutInfo.class.getMethod("getIcon");
            icon = (Icon) getIcon.invoke(orig);
        } catch (Throwable ignored) {
        }
        if (icon == null) {
            try {
                Field f = ShortcutInfo.class.getDeclaredField("mIcon");
                f.setAccessible(true);
                icon = (Icon) f.get(orig);
            } catch (Throwable ignored) {
            }
        }
        if (icon == null) {
            return null;
        }
        try {
            int type = icon.getType();
            if (type == Icon.TYPE_BITMAP || type == Icon.TYPE_ADAPTIVE_BITMAP) {
                return icon;
            }
            Drawable d = icon.loadDrawable(ctx);
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                return Icon.createWithBitmap(((BitmapDrawable) d).getBitmap());
            }
            if (d != null) {
                int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 192;
                int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 192;
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                d.setBounds(0, 0, w, h);
                d.draw(canvas);
                return Icon.createWithBitmap(bmp);
            }
        } catch (Throwable e) {
            Slog.w("IShortcutManagerProxy", "Failed to convert shortcut icon: " + e.getMessage());
        }
        return icon;
    }

    @ProxyMethod("setDynamicShortcuts")
    public static class SetDynamicShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return true;
        }
    }

    @ProxyMethod("addDynamicShortcuts")
    public static class AddDynamicShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return true;
        }
    }

    @ProxyMethod("createShortcutResultIntent")
    public static class CreateShortcutResultIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return new Intent();
        }
    }

    @ProxyMethod("pushDynamicShortcut")
    public static class pushDynamicShortcut extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        MethodParameterUtils.replaceAllAppPkg(args);
        return super.invoke(proxy, method, args);
    }
}
