package top.niunaijun.blackbox.core.system.notification;

import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;


public class NotificationRecord {
    public final Map<String, NotificationChannel> mNotificationChannels = new HashMap<>();
    public final Map<String, NotificationChannelGroup> mNotificationChannelGroups = new HashMap<>();
    // Cover immediate cancelAll before a newly submitted row appears in Android's snapshot.
    final LinkedHashSet<android.util.Pair<String,Integer>> recent = new LinkedHashSet<>();
}
