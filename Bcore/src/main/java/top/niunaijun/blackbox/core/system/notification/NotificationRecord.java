package top.niunaijun.blackbox.core.system.notification;

import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;


public class NotificationRecord {
    public final Map<String, NotificationChannel> mNotificationChannels = new HashMap<>();
    public final Map<String, NotificationChannelGroup> mNotificationChannelGroups = new HashMap<>();
    public final Set<Integer> mIds = new HashSet<>();
    public final Map<String, ActiveNotification> mActiveNotifications = new HashMap<>();

    public static final class ActiveNotification {
        public final String blackTag;
        public final int id;

        public ActiveNotification(String blackTag, int id) {
            this.blackTag = blackTag;
            this.id = id;
        }
    }
}
