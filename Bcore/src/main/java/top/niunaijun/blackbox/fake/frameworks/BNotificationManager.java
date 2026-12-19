package top.niunaijun.blackbox.fake.frameworks;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.ServiceManager;
import top.niunaijun.blackbox.core.system.notification.IBNotificationManagerService;
import top.niunaijun.blackbox.utils.NotificationIconHelper;


public class BNotificationManager extends BlackManager<IBNotificationManagerService> {
    private static final BNotificationManager sNotificationManager = new BNotificationManager();

    public static BNotificationManager get() {
        return sNotificationManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.NOTIFICATION_MANAGER;
    }

    private static String resolvePkg(String packageName) {
        if (packageName != null && !packageName.isEmpty()) {
            return packageName;
        }
        return BActivityThread.getAppPackageName();
    }

    public NotificationChannel getNotificationChannel(String channelId) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                return service.getNotificationChannel(resolvePkg(null), channelId, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return null;
    }

    public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                return service.getNotificationChannelGroups(resolvePkg(packageName), BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return new ArrayList<>();
    }

    public void createNotificationChannel(NotificationChannel notificationChannel) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.createNotificationChannel(resolvePkg(null), notificationChannel, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void deleteNotificationChannel(String channelId) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.deleteNotificationChannel(resolvePkg(null), channelId, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void createNotificationChannelGroup(NotificationChannelGroup notificationChannelGroup) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.createNotificationChannelGroup(resolvePkg(null), notificationChannelGroup, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void deleteNotificationChannelGroup(String groupId) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.deleteNotificationChannelGroup(resolvePkg(null), groupId, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void enqueueNotificationWithTag(int id, String tag, Notification notification) {
        try {
            // Convert foreign virtual-app resource/URI icons to portable Bitmaps in the client
            // process while full split-APK Resources are available, prior to Binder IPC.
            NotificationIconHelper.sanitizeInClient(BActivityThread.getApplication(), notification);
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.enqueueNotificationWithTag(resolvePkg(null), id, tag, notification, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void cancelNotificationWithTag(int id, String tag) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.cancelNotificationWithTag(resolvePkg(null), id, tag, BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public void cancelAllNotifications() {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                service.cancelAllNotifications(resolvePkg(null), BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    public List<NotificationChannel> getNotificationChannels(String packageName) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                return service.getNotificationChannels(resolvePkg(packageName), BActivityThread.getUserId());
            }
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return new ArrayList<>();
    }

    public String ensureForegroundChannel(String channelId) {
        try {
            IBNotificationManagerService service = getService();
            if (service != null) {
                return service.ensureForegroundChannel(
                        BActivityThread.getAppPackageName(),
                        channelId,
                        BActivityThread.getUserId()
                );
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }
}
