package top.niunaijun.blackbox.fake.service;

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
                                    rewritten.add(rewriteShortcutInfo((ShortcutInfo) item));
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
                Slog.w("IShortcutManagerProxy", "updateShortcuts fallback: " + e.getMessage());
                return true;
            }
        }
    }

    private static ShortcutInfo rewriteShortcutInfo(ShortcutInfo orig) {
        Context hostCtx = BlackBoxCore.getContext();
        Context appCtx = BActivityThread.getApplication();
        int bUserId = BActivityThread.getUserId();
        String appPkg = BActivityThread.getAppPackageName();
        if (appPkg == null || appPkg.isEmpty()) {
            appPkg = orig.getPackage();
        }

        String shortcutId = "b_" + bUserId + "_" + appPkg + "_" + orig.getId();
        CharSequence shortLabel = orig.getShortLabel();
        if (shortLabel == null || shortLabel.length() == 0) {
            shortLabel = appPkg;
        }
        CharSequence longLabel = orig.getLongLabel();

        Intent launchIntent = new Intent(Intent.ACTION_MAIN);
        launchIntent.setClassName(
                BlackBoxCore.getHostPkg(),
                "top.niunaijun.blackboxa.view.main.ShortcutActivity"
        );
        launchIntent.putExtra("pkg", appPkg);
        launchIntent.putExtra("userId", bUserId);

        // Preserve the original shortcut deep-link intent (action, data URI, component, extras)
        // as an intent:// URI string so ShortcutManager persists it cleanly and tapping the icon
        // jumps directly to the specific Space/thread instead of the generic main chat screen.
        Intent origIntent = orig.getIntent();
        if (origIntent == null) {
            Intent[] origIntents = orig.getIntents();
            if (origIntents != null && origIntents.length > 0) {
                origIntent = origIntents[origIntents.length - 1];
            }
        }
        if (origIntent != null) {
            try {
                launchIntent.putExtra("target_intent_uri", origIntent.toUri(Intent.URI_INTENT_SCHEME));
            } catch (Throwable e) {
                Slog.w("IShortcutManagerProxy", "Failed to serialize shortcut target intent: " + e.getMessage());
            }
        }

        ShortcutInfo.Builder builder = new ShortcutInfo.Builder(hostCtx, shortcutId)
                .setShortLabel(shortLabel)
                .setIntent(launchIntent);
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
            ShortcutInfo rewritten = rewriteShortcutInfo(orig);
            args[shortcutIndex] = rewritten;
            if (args.length > 0 && args[0] instanceof String) {
                args[0] = BlackBoxCore.getHostPkg();
            }

            Slog.d(TAG, "Forwarding " + method.getName() + " id=" + rewritten.getId() + " label=" + rewritten.getShortLabel());
            try {
                return method.invoke(who, args);
            } catch (Throwable firstErr) {
                if (intentSenderIndex >= 0 && args[intentSenderIndex] != null) {
                    Slog.w(TAG, "Retrying " + method.getName() + " without IntentSender: " + firstErr.getMessage());
                    args[intentSenderIndex] = null;
                    return method.invoke(who, args);
                }
                throw firstErr;
            }
        } catch (Throwable e) {
            Slog.e(TAG, "Error forwarding " + method.getName(), e);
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
