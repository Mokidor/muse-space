package top.niunaijun.blackbox.fake.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.content.Context;
import android.os.Build;
import android.service.notification.StatusBarNotification;

import androidx.annotation.RequiresApi;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import black.android.app.BRNotificationManager;
import black.android.app.BRNotificationO;
import black.android.content.pm.BRParceledListSlice;
import black.android.service.notification.BRStatusBarNotification;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.notification.BNotificationManagerService;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationRoute;
import top.niunaijun.blackbox.fake.frameworks.BNotificationManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class INotificationManagerProxy extends BinderInvocationStub {
    public static final String TAG = "INotificationManagerProxy";

    private static final Set<String> HANDLED_METHODS = new HashSet<>(Arrays.asList(
            "getNotificationChannel",
            "getNotificationChannelWithConversation",
            "getNotificationChannelForPackage",
            "getNotificationChannels",
            "getNotificationChannelsForPackage",
            "cancelNotificationWithTag",
            "cancelAllNotifications",
            "enqueueNotificationWithTag",
            "createNotificationChannels",
            "createNotificationChannelsForPackage",
            "deleteNotificationChannel",
            "createNotificationChannelGroups",
            "deleteNotificationChannelGroup",
            "getNotificationChannelGroups",
            "getNotificationChannelGroupsForPackage",
            "areNotificationsEnabled",
            "areNotificationsEnabledWithAttribution",
            "areNotificationsEnabledForPackage",
            "getActiveNotifications",
            "getActiveNotificationsWithAttribution",
            "getAppActiveNotifications"
    ));

    // In-process transient cache (guest process RAM only, never persisted or sent to system)
    // so getActiveNotifications() inside the guest can recover its non-null tag strings from msn1: hashes.
    private static final Map<String, String> LOCAL_ROUTE_TAGS = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 256;
                }
            }
    );

    public INotificationManagerProxy() {
        super(BRNotificationManager.get().getService().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRNotificationManager.get().getService();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRNotificationManager.get()._set_sService(getProxyInvocation());
        replaceSystemService(Context.NOTIFICATION_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        // Do not rewrite a tag, channelId, or groupId that happens to equal a virtual package name.
        // Only rewrite caller identity args on pass-through (unhooked) methods.
        String name = method.getName();
        if (args != null && !HANDLED_METHODS.contains(name)) {
            rewritePassThroughArgs(args);
        }
        boolean appCheck = "areNotificationsEnabled".equals(name)
                || "areNotificationsEnabledWithAttribution".equals(name)
                || "areNotificationsEnabledForPackage".equals(name);
        try {
            Object result = super.invoke(proxy, method, args);
            if (appCheck && result instanceof Boolean) {
                NotificationChecks.client((Boolean) result
                        ? NotificationChecks.Client.app_check_on
                        : NotificationChecks.Client.app_check_off);
            }
            return result;
        } catch (InvocationTargetException e) {
            if (appCheck) NotificationChecks.client(NotificationChecks.Client.app_check_error);
            throw e.getCause() != null ? e.getCause() : e;
        } catch (Throwable error) {
            if (appCheck) NotificationChecks.client(NotificationChecks.Client.app_check_error);
            throw error;
        }
    }

    private static void rewritePassThroughArgs(Object[] args) {
        String virtualPkg = BActivityThread.getAppPackageName();
        String hostPkg = BlackBoxCore.getHostPkg();
        int hostUid = BlackBoxCore.getHostUid();
        int virtualUserId = BActivityThread.getUserId();
        int hostUserId = BlackBoxCore.getHostUserId();

        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof String) {
                String s = (String) arg;
                if (s.equals(virtualPkg)
                        || (i == 0 && !hostPkg.equals(s) && BlackBoxCore.get().isInstalled(s, virtualUserId))) {
                    args[i] = hostPkg;
                }
            } else if (arg instanceof Integer) {
                int val = (Integer) arg;
                if (isVirtualUid(val)) {
                    args[i] = hostUid;
                } else if (i == args.length - 1 && val == virtualUserId && virtualUserId != hostUserId) {
                    args[i] = hostUserId;
                }
            }
        }
    }

    private static boolean isVirtualUid(int uid) {
        int bUid = BlackBoxCore.getBUid();
        int bAppId = BActivityThread.getBAppId();
        return (bUid > 0 && uid == bUid) || (bAppId > 0 && uid == bAppId);
    }

    private static Object invokeUnwrapped(Object who, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(who, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    /**
     * AOSP signatures:
     * - API 30+: getNotificationChannel(String callingPkg, int userId, String pkg, String channelId)
     * - API 30+ conversation overload: getNotificationChannel(String callingPkg, int userId, String pkg, String channelId, String conversationId)
     * - API 26-29: getNotificationChannel(String pkg, String channelId)
     */
    @ProxyMethod("getNotificationChannel")
    public static class GetNotificationChannel extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String channelId = null;
            if (args != null) {
                if (BuildCompat.isR() && args.length >= 4 && args[3] instanceof String) {
                    channelId = (String) args[3];
                } else if (args.length >= 2 && args[1] instanceof String) {
                    channelId = (String) args[1];
                } else {
                    for (int i = args.length - 1; i >= 0; i--) {
                        if (args[i] instanceof String) {
                            channelId = (String) args[i];
                            break;
                        }
                    }
                }
            }
            if (channelId == null) {
                return null;
            }
            return BNotificationManager.get().getNotificationChannel(channelId);
        }
    }

    @ProxyMethod("getNotificationChannelWithConversation")
    public static class GetNotificationChannelWithConversation extends GetNotificationChannel {
    }

    /**
     * AOSP: getNotificationChannelForPackage(String pkg, int uid, String channelId, String conversationId, boolean includeDeleted)
     */
    @ProxyMethod("getNotificationChannelForPackage")
    public static class GetNotificationChannelForPackage extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String channelId = (args != null && args.length >= 3 && args[2] instanceof String)
                    ? (String) args[2]
                    : null;
            if (channelId == null) {
                return null;
            }
            return BNotificationManager.get().getNotificationChannel(channelId);
        }
    }

    @ProxyMethod("getNotificationChannels")
    public static class GetNotificationChannels extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<NotificationChannel> notificationChannels =
                    BNotificationManager.get().getNotificationChannels(BActivityThread.getAppPackageName());
            return ParceledListSliceCompat.create(notificationChannels);
        }
    }

    @ProxyMethod("getNotificationChannelsForPackage")
    public static class GetNotificationChannelsForPackage extends GetNotificationChannels {
    }

    // Never forward a guest cancelAll as a host-wide Android cancellation.
    @ProxyMethod("cancelAllNotifications")
    public static class CancelAllForCaller extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            BNotificationManager.get().cancelAllForCaller();
            return 0;
        }
    }

    /**
     * AOSP:
     * - API 30+: cancelNotificationWithTag(String pkg, String opPkg, String tag, int id, int userId)
     * - Pre-API 30: cancelNotificationWithTag(String pkg, String tag, int id, int userId)
     */
    @ProxyMethod("cancelNotificationWithTag")
    public static class CancelNotificationWithTag extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int tagIdx = getTagIndex(args);
            String tag = (String) args[tagIdx];
            int id = (Integer) args[tagIdx + 1];
            BNotificationManager.get().cancelNotificationWithTag(id, tag);
            return 0;
        }

        private int getTagIndex(Object[] args) {
            if (BuildCompat.isR() && args != null && args.length >= 5) {
                return 2;
            }
            return 1;
        }
    }

    /**
     * AOSP: enqueueNotificationWithTag(String pkg, String opPkg, String tag, int id, Notification notification, int userId)
     */
    @ProxyMethod("enqueueNotificationWithTag")
    public static class EnqueueNotificationWithTag extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String tag = (String) args[2];
            int id = (Integer) args[3];
            Notification notification = MethodParameterUtils.getFirstParam(args, Notification.class);
            if (tag != null) {
                try {
                    String appPkg = BActivityThread.getAppPackageName();
                    int userId = BActivityThread.getUserId();
                    if (appPkg != null && !appPkg.isEmpty() && userId >= 0) {
                        LOCAL_ROUTE_TAGS.put(NotificationRoute.tag(appPkg, userId, tag), tag);
                    }
                } catch (Throwable ignored) {
                }
            }
            BNotificationManager.get().enqueueNotificationWithTag(id, tag, notification);
            return 0;
        }
    }

    /**
     * Handles both createNotificationChannels(String pkg, ParceledListSlice)
     * and createNotificationChannelsForPackage(String pkg, int uid, ParceledListSlice).
     */
    @ProxyMethod("createNotificationChannels")
    @RequiresApi(api = Build.VERSION_CODES.O)
    public static class CreateNotificationChannels extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object slice = findParceledListSlice(args);
            if (slice == null) {
                return 0;
            }
            List<?> list = BRParceledListSlice.get(slice).getList();
            if (list == null) {
                return 0;
            }
            for (Object o : list) {
                if (o instanceof NotificationChannel) {
                    BNotificationManager.get().createNotificationChannel((NotificationChannel) o);
                }
            }
            return 0;
        }
    }

    @ProxyMethod("createNotificationChannelsForPackage")
    @RequiresApi(api = Build.VERSION_CODES.O)
    public static class CreateNotificationChannelsForPackage extends CreateNotificationChannels {
    }

    @ProxyMethod("deleteNotificationChannel")
    public static class DeleteNotificationChannel extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 2 && args[1] instanceof String) {
                BNotificationManager.get().deleteNotificationChannel((String) args[1]);
            }
            return 0;
        }
    }

    @ProxyMethod("createNotificationChannelGroups")
    @RequiresApi(api = Build.VERSION_CODES.O)
    public static class CreateNotificationChannelGroups extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object slice = findParceledListSlice(args);
            if (slice == null) {
                return 0;
            }
            List<?> list = BRParceledListSlice.get(slice).getList();
            if (list == null) {
                return 0;
            }
            for (Object o : list) {
                if (o instanceof NotificationChannelGroup) {
                    BNotificationManager.get().createNotificationChannelGroup((NotificationChannelGroup) o);
                }
            }
            return 0;
        }
    }

    @ProxyMethod("deleteNotificationChannelGroup")
    public static class DeleteNotificationChannelGroup extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 2 && args[1] instanceof String) {
                BNotificationManager.get().deleteNotificationChannelGroup((String) args[1]);
            }
            return 0;
        }
    }

    @ProxyMethod("getNotificationChannelGroups")
    public static class GetNotificationChannelGroups extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<NotificationChannelGroup> notificationChannelGroups =
                    BNotificationManager.get().getNotificationChannelGroups(BActivityThread.getAppPackageName());
            return ParceledListSliceCompat.create(notificationChannelGroups);
        }
    }

    @ProxyMethod("getNotificationChannelGroupsForPackage")
    public static class GetNotificationChannelGroupsForPackage extends GetNotificationChannelGroups {
    }

    /**
     * Reflects real host notification-enabled state with rewritten hostPkg / hostUid so virtual apps
     * accurately detect whether the user granted POST_NOTIFICATIONS / enabled notifications.
     */
    @ProxyMethod("areNotificationsEnabled")
    public static class AreNotificationsEnabled extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof String) {
                args[0] = BlackBoxCore.getHostPkg();
            }
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("areNotificationsEnabledWithAttribution")
    public static class AreNotificationsEnabledWithAttribution extends AreNotificationsEnabled {
    }

    @ProxyMethod("areNotificationsEnabledForPackage")
    public static class AreNotificationsEnabledForPackage extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null) {
                if (args.length > 0 && args[0] instanceof String) {
                    args[0] = BlackBoxCore.getHostPkg();
                }
                if (args.length > 1 && args[1] instanceof Integer) {
                    args[1] = BlackBoxCore.getHostUid();
                }
            }
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("getActiveNotifications")
    public static class GetActiveNotifications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return filterActiveNotifications(who, method, args, false);
        }
    }

    @ProxyMethod("getActiveNotificationsWithAttribution")
    public static class GetActiveNotificationsWithAttribution extends GetActiveNotifications {
    }

    @ProxyMethod("getAppActiveNotifications")
    public static class GetAppActiveNotifications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return filterActiveNotifications(who, method, args, true);
        }
    }

    private static Object filterActiveNotifications(Object who, Method method, Object[] args, boolean asSlice) {
        try {
            String appPkg = BActivityThread.getAppPackageName();
            int userId = BActivityThread.getUserId();
            if (appPkg == null || appPkg.isEmpty() || userId < 0) {
                return asSlice ? ParceledListSliceCompat.create(new ArrayList<>()) : new StatusBarNotification[0];
            }
            if (args != null) {
                if (args.length > 0 && args[0] instanceof String) {
                    args[0] = BlackBoxCore.getHostPkg();
                }
                if (args.length > 1 && args[args.length - 1] instanceof Integer) {
                    int val = (Integer) args[args.length - 1];
                    if (val == userId && val != BlackBoxCore.getHostUserId()) {
                        args[args.length - 1] = BlackBoxCore.getHostUserId();
                    }
                }
            }
            Object raw = invokeUnwrapped(who, method, args);
            String scopePrefix = NotificationRoute.prefix(appPkg, userId);

            List<StatusBarNotification> filtered = new ArrayList<>();
            if (raw instanceof StatusBarNotification[]) {
                for (StatusBarNotification sbn : (StatusBarNotification[]) raw) {
                    if (sbn != null && sbn.getTag() != null && sbn.getTag().startsWith(scopePrefix)) {
                        restoreStatusBarNotification(sbn, appPkg, scopePrefix);
                        filtered.add(sbn);
                    }
                }
            } else if (raw != null && raw.getClass().getName().endsWith("ParceledListSlice")) {
                List<?> list = BRParceledListSlice.get(raw).getList();
                if (list != null) {
                    for (Object item : list) {
                        if (item instanceof StatusBarNotification) {
                            StatusBarNotification sbn = (StatusBarNotification) item;
                            if (sbn.getTag() != null && sbn.getTag().startsWith(scopePrefix)) {
                                restoreStatusBarNotification(sbn, appPkg, scopePrefix);
                                filtered.add(sbn);
                            }
                        }
                    }
                }
            }
            if (asSlice) {
                return ParceledListSliceCompat.create(filtered);
            }
            return filtered.toArray(new StatusBarNotification[0]);
        } catch (Throwable t) {
            Slog.w(TAG, "filterActiveNotifications failed: " + t.getMessage());
            return asSlice ? ParceledListSliceCompat.create(new ArrayList<>()) : new StatusBarNotification[0];
        }
    }

    private static void restoreStatusBarNotification(StatusBarNotification sbn, String appPkg, String scopePrefix) {
        try {
            String routeTag = sbn.getTag();
            String origTag;
            if ((scopePrefix + "none").equals(routeTag)) {
                origTag = null;
            } else {
                origTag = LOCAL_ROUTE_TAGS.get(routeTag);
            }
            BRStatusBarNotification.get(sbn)._set_pkg(appPkg);
            BRStatusBarNotification.get(sbn)._set_opPkg(appPkg);
            BRStatusBarNotification.get(sbn)._set_tag(origTag);
            if (sbn.getNotification() != null) {
                Notification notif = sbn.getNotification();
                if (BuildCompat.isOreo() && BRNotificationO.get(notif)._check_mChannelId() != null) {
                    String chId = BRNotificationO.get(notif).mChannelId();
                    BRNotificationO.get(notif)._set_mChannelId(BNotificationManagerService.getRealChannelId(chId));
                }
                if (BRNotificationO.get(notif)._check_mGroupKey() != null) {
                    String groupKey = BRNotificationO.get(notif).mGroupKey();
                    if (groupKey != null) {
                        String realGroupKey = BNotificationManagerService.getRealGroupId(groupKey);
                        if (realGroupKey != null && realGroupKey.contains(BNotificationManagerService.CHANNEL_BLACK)) {
                            realGroupKey = BNotificationManagerService.getRealChannelId(realGroupKey);
                        }
                        BRNotificationO.get(notif)._set_mGroupKey(realGroupKey);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object findParceledListSlice(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg != null && arg.getClass().getName().endsWith("ParceledListSlice")) {
                return arg;
            }
        }
        return null;
    }
}
