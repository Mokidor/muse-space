package top.niunaijun.blackbox.fake.frameworks;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.content.Context;
import android.os.RemoteException;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.ServiceManager;
import top.niunaijun.blackbox.core.system.notification.IBNotificationManagerService;


public class BNotificationManager extends BlackManager<IBNotificationManagerService> {
    private static final BNotificationManager sNotificationManager = new BNotificationManager();

    private static volatile Method sGetApplicationMethod;
    private static volatile Method sSanitizeInClientMethod;
    private static volatile boolean sClientSanitizerChecked;

    public static BNotificationManager get() {
        return sNotificationManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.NOTIFICATION_MANAGER;
    }

    // BlackManager can return null during its post-disconnect cooldown.
    // Resolve before each operation. Never replay an IPC after dispatch.
    private IBNotificationManagerService serviceForCall() throws RemoteException {
        IBNotificationManagerService service = getService();
        if (service == null || !service.asBinder().isBinderAlive()) {
            service = IBNotificationManagerService.Stub.asInterface(
                    BlackBoxCore.get().getService(getServiceName()));
            if (service == null || !service.asBinder().isBinderAlive()) throw new RemoteException();
        }
        return service;
    }

    private static void sanitizeClientIcons(Notification notification) {
        if (notification == null) {
            return;
        }
        try {
            Method sanitize = sSanitizeInClientMethod;
            Method getApp = sGetApplicationMethod;
            if (!sClientSanitizerChecked) {
                sClientSanitizerChecked = true;
                try {
                    getApp = BActivityThread.class.getMethod("getApplication");
                    Class<?> helper = Class.forName("top.niunaijun.blackbox.utils.NotificationIconHelper");
                    sanitize = helper.getMethod("sanitizeInClient", Context.class, Notification.class);
                    sGetApplicationMethod = getApp;
                    sSanitizeInClientMethod = sanitize;
                } catch (Throwable ignored) {
                }
            }
            if (sanitize != null) {
                Context appCtx = getApp != null ? (Context) getApp.invoke(null) : null;
                sanitize.invoke(null, appCtx, notification);
            }
        } catch (Throwable ignored) {
        }
    }

    public NotificationChannel getNotificationChannel(String channelId) {
        try {
            return serviceForCall().getNotificationChannel(channelId, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
        return null;
    }

    public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName) {
        try {
            return serviceForCall().getNotificationChannelGroups(packageName, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
        return new ArrayList<>();
    }

    public void createNotificationChannel(NotificationChannel notificationChannel) {
        try {
            serviceForCall().createNotificationChannel(notificationChannel, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
    }

    public void deleteNotificationChannel(String channelId) {
        try {
            serviceForCall().deleteNotificationChannel(channelId, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
    }

    public void createNotificationChannelGroup(NotificationChannelGroup notificationChannelGroup) {
        try {
            serviceForCall().createNotificationChannelGroup(notificationChannelGroup, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
    }

    public void deleteNotificationChannelGroup(String groupId) {
        try {
            serviceForCall().deleteNotificationChannelGroup(groupId, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
    }

    public void enqueueNotificationWithTag(int id, String tag, Notification notification) {
        NotificationChecks.attempted();
        try {
            sanitizeClientIcons(notification);
            serviceForCall().enqueueNotificationWithTag(id, tag, notification, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.ipcFailed();
        }
    }

    public void cancelAllForCaller() {
        try {
            serviceForCall().cancelAllForCaller(BActivityThread.getUserId());
        } catch (RemoteException ignored) {
            android.util.Log.w("MuseNotifications", "event=cancel_ipc_failed");
        }
    }

    public void cancelNotificationWithTag(int id, String tag) {
        try {
            serviceForCall().cancelNotificationWithTag(id, tag, BActivityThread.getUserId());
        } catch (RemoteException e) {
            android.util.Log.w("MuseNotifications", "event=cancel_ipc_failed");
        }
    }

    public List<NotificationChannel> getNotificationChannels(String packageName) {
        try {
            return serviceForCall().getNotificationChannels(packageName, BActivityThread.getUserId());
        } catch (RemoteException e) {
            NotificationChecks.setupFailed();
        }
        return new ArrayList<>();
    }

    public String ensureForegroundChannel(String channelId) {
        try {
            return serviceForCall().ensureForegroundChannel(channelId, BActivityThread.getUserId());
        } catch (Throwable e) {
            NotificationChecks.setupFailed();
        }
        return null;
    }
}
