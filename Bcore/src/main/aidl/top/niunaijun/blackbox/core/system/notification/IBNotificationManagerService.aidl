// IBNotificationManagerService.aidl
package top.niunaijun.blackbox.core.system.notification;

// Declare any non-default types here with import statements
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;

interface IBNotificationManagerService {

    NotificationChannel getNotificationChannel(String packageName, String channelId, int userId);

    List<NotificationChannel> getNotificationChannels(String packageName, int userId);

    List<NotificationChannelGroup> getNotificationChannelGroups(String packageName, int userId);

    void createNotificationChannel(String packageName, in NotificationChannel notificationChannel, int userId);

    void deleteNotificationChannel(String packageName, String channelId, int userId);

    void createNotificationChannelGroup(String packageName, in NotificationChannelGroup notificationChannelGroup, int userId);

    void deleteNotificationChannelGroup(String packageName, String groupId, int userId);

    void enqueueNotificationWithTag(String packageName, int id, String tag, in Notification notification, int userId);

    void cancelNotificationWithTag(String packageName, int id, String tag, int userId);

    void cancelAllNotifications(String packageName, int userId);

    String ensureForegroundChannel(String packageName, String channelId, int userId);
}