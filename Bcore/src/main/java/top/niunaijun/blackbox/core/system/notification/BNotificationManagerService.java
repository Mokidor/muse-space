package top.niunaijun.blackbox.core.system.notification;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Binder;
import android.os.Build;
import android.os.RemoteException;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import black.android.app.BRNotificationChannel;
import black.android.app.BRNotificationChannelGroup;
import black.android.app.BRNotificationO;
import black.android.app.NotificationChannelContext;
import black.android.app.NotificationChannelGroupContext;
import black.android.app.NotificationOContext;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.utils.NotificationIconHelper;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class BNotificationManagerService extends IBNotificationManagerService.Stub implements ISystemService {
    private static final String TAG = "BNotificationManager";
    private final static BNotificationManagerService sService = new BNotificationManagerService();
    public static final String CHANNEL_BLACK = "@black-";
    public static final String GROUP_BLACK = "@black-group-";
    public static final String TAG_PREFIX = "@b:";
    private static final String DEFAULT_CHANNEL_ID = "default";

    private NotificationChannelManager mNotificationChannelManager;
    private final Map<String, NotificationRecord> mNotificationRecords = new HashMap<>();

    private final NotificationManager mRealNotificationManager =
            (NotificationManager) BlackBoxCore.getContext().getSystemService(Context.NOTIFICATION_SERVICE);

    public static BNotificationManagerService get() {
        return sService;
    }

    @Override
    public void systemReady() {
        mNotificationChannelManager = NotificationChannelManager.get();
    }

    private NotificationRecord getNotificationRecord(String packageName, int userId) {
        String key = packageName + "-" + userId;
        synchronized (mNotificationRecords) {
            NotificationRecord notificationRecord = mNotificationRecords.get(key);
            if (notificationRecord == null) {
                notificationRecord = new NotificationRecord();
                mNotificationRecords.put(key, notificationRecord);
            }
            return notificationRecord;
        }
    }

    private void removeNotificationRecord(String packageName, int userId) {
        String key = packageName + "-" + userId;
        synchronized (mNotificationRecords) {
            mNotificationRecords.remove(key);
        }
    }

    private String resolvePackageName(String passedPackageName, int userId) {
        int callingPid = Binder.getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid != null) {
            return processByPid.getPackageName();
        }
        if (!TextUtils.isEmpty(passedPackageName)) {
            BProcessManagerService.get().backfillProcessPid(callingPid, passedPackageName, userId);
            Log.w(TAG, "findProcessByPid miss for pid=" + callingPid
                    + ", resolved via packageName=" + passedPackageName + " user=" + userId);
            return passedPackageName;
        }
        Log.w(TAG, "Unable to resolve caller package for pid=" + callingPid + " user=" + userId);
        return null;
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public NotificationChannel getNotificationChannel(String packageName, String channelId, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null || channelId == null) {
            return null;
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            NotificationChannel cached = notificationRecord.mNotificationChannels.get(channelId);
            if (cached != null) {
                return cached;
            }
            // After a reboot, the in-memory map is empty even though Android persisted the channel.
            if (BuildCompat.isOreo()) {
                NotificationChannel real = mRealNotificationManager.getNotificationChannel(getBlackChannelId(pkg, channelId, userId));
                if (real == null) {
                    // Legacy channel ID format compatibility (@black-<userId>)
                    real = mRealNotificationManager.getNotificationChannel(getLegacyBlackChannelId(channelId, userId));
                }
                if (real != null) {
                    NotificationChannel copy = copyChannelWithOriginalId(real, channelId);
                    notificationRecord.mNotificationChannels.put(channelId, copy);
                    return copy;
                }
            }
            return null;
        }
    }

    @Override
    public List<NotificationChannel> getNotificationChannels(String packageName, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return new ArrayList<>();
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            if (notificationRecord.mNotificationChannels.isEmpty() && BuildCompat.isOreo()) {
                String pkgSuffix = getChannelSuffix(pkg, userId);
                List<NotificationChannel> realChannels = mRealNotificationManager.getNotificationChannels();
                if (realChannels != null) {
                    for (NotificationChannel real : realChannels) {
                        if (real != null && real.getId() != null && real.getId().endsWith(pkgSuffix)) {
                            String origId = getRealChannelId(real.getId());
                            NotificationChannel copy = copyChannelWithOriginalId(real, origId);
                            notificationRecord.mNotificationChannels.put(origId, copy);
                        }
                    }
                }
            }
            return new ArrayList<>(notificationRecord.mNotificationChannels.values());
        }
    }

    @Override
    public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return new ArrayList<>();
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            if (notificationRecord.mNotificationChannelGroups.isEmpty() && BuildCompat.isOreo()) {
                String groupSuffix = getGroupSuffix(pkg, userId);
                List<NotificationChannelGroup> realGroups = mRealNotificationManager.getNotificationChannelGroups();
                if (realGroups != null) {
                    for (NotificationChannelGroup real : realGroups) {
                        if (real != null && real.getId() != null && real.getId().endsWith(groupSuffix)) {
                            String origId = getRealGroupId(real.getId());
                            NotificationChannelGroup copy = new NotificationChannelGroup(origId, real.getName());
                            notificationRecord.mNotificationChannelGroups.put(origId, copy);
                        }
                    }
                }
            }
            return new ArrayList<>(notificationRecord.mNotificationChannelGroups.values());
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannel(String packageName, NotificationChannel notificationChannel, int userId) {
        if (notificationChannel == null) {
            return;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        String origGroupId = notificationChannel.getGroup();
        handleNotificationChannel(pkg, notificationChannel, userId);

        // Ensure referenced NotificationChannelGroup exists in host NotificationManager before
        // creating the channel; otherwise Android throws IllegalArgumentException.
        String mappedGroupId = notificationChannel.getGroup();
        if (!TextUtils.isEmpty(mappedGroupId)) {
            ensureHostChannelGroupExists(mappedGroupId, origGroupId, userId);
        }

        try {
            mRealNotificationManager.createNotificationChannel(notificationChannel);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "createNotificationChannel failed with group=" + mappedGroupId
                    + ", retrying without group: " + e.getMessage());
            notificationChannel.setGroup(null);
            mRealNotificationManager.createNotificationChannel(notificationChannel);
        }

        resetNotificationChannel(notificationChannel, origGroupId);
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            notificationRecord.mNotificationChannels.put(notificationChannel.getId(), notificationChannel);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void deleteNotificationChannel(String packageName, String channelId, int userId) {
        if (channelId == null) {
            return;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            notificationRecord.mNotificationChannels.remove(channelId);
        }
        // Always delete from host NotificationManager even if the in-memory cache is empty after reboot.
        mRealNotificationManager.deleteNotificationChannel(getBlackChannelId(pkg, channelId, userId));
        mRealNotificationManager.deleteNotificationChannel(getLegacyBlackChannelId(channelId, userId));
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannelGroup(String packageName, NotificationChannelGroup notificationChannelGroup, int userId) {
        if (notificationChannelGroup == null) {
            return;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String blackGroupId = getBlackGroupId(pkg, groupId, userId);
        groupContext._set_mId(blackGroupId);
        mRealNotificationManager.createNotificationChannelGroup(notificationChannelGroup);

        List<NotificationChannel> notificationChannels = groupContext.mChannels();
        if (notificationChannels != null) {
            for (NotificationChannel notificationChannel : notificationChannels) {
                createNotificationChannel(pkg, notificationChannel, userId);
            }
        }

        resetNotificationGroup(notificationChannelGroup);
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.put(notificationChannelGroup.getId(), notificationChannelGroup);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void deleteNotificationChannelGroup(String packageName, String groupId, int userId) {
        if (groupId == null) {
            return;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.remove(groupId);
        }
        mRealNotificationManager.deleteNotificationChannelGroup(getBlackGroupId(pkg, groupId, userId));
    }

    @Override
    public void enqueueNotificationWithTag(String packageName, int id, String tag, Notification notification, int userId) {
        if (notification == null) {
            return;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }

        if (BuildCompat.isOreo()) {
            NotificationOContext notificationOContext = BRNotificationO.get(notification);
            if (notificationOContext._check_mChannelId() != null) {
                String origChannelId = notificationOContext.mChannelId();
                if (TextUtils.isEmpty(origChannelId)) {
                    origChannelId = DEFAULT_CHANNEL_ID;
                }
                String blackChannelId = getBlackChannelId(pkg, origChannelId, userId);
                // Ensure channel exists in system NotificationManager so Android never drops it.
                if (mRealNotificationManager.getNotificationChannel(blackChannelId) == null) {
                    NotificationChannel fallback = new NotificationChannel(
                            blackChannelId,
                            "Space " + (userId + 1) + " Notifications",
                            NotificationManager.IMPORTANCE_HIGH
                    );
                    fallback.setShowBadge(true);
                    fallback.enableVibration(true);
                    mRealNotificationManager.createNotificationChannel(fallback);
                }
                notificationOContext._set_mChannelId(blackChannelId);
            }

            if (notificationOContext._check_mGroupKey() != null) {
                String origGroupKey = notificationOContext.mGroupKey();
                if (!TextUtils.isEmpty(origGroupKey)) {
                    String blackGroupId = getBlackGroupId(pkg, origGroupKey, userId);
                    notificationOContext._set_mGroupKey(blackGroupId);
                }
            }
        }

        String blackTag = getBlackTag(pkg, userId, tag);
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mActiveNotifications) {
            notificationRecord.mActiveNotifications.put(
                    activeKey(blackTag, id),
                    new NotificationRecord.ActiveNotification(blackTag, id)
            );
        }

        NotificationIconHelper.sanitizeInServer(notification, pkg);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !mRealNotificationManager.areNotificationsEnabled()) {
            Log.w(TAG, "Host notifications are disabled in system settings; notification for pkg="
                    + pkg + " user=" + userId + " will be suppressed by Android");
        }
        try {
            mRealNotificationManager.notify(blackTag, id, notification);
            Log.i(TAG, "Posted notification id=" + id + " tag=" + blackTag
                    + " pkg=" + pkg + " user=" + userId);
        } catch (Throwable t) {
            Log.e(TAG, "Failed to post notification pkg="
                    + pkg + " user=" + userId + ": " + t.getMessage(), t);
        }
    }

    @Override
    public void cancelNotificationWithTag(String packageName, int id, String tag, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        String blackTag = getBlackTag(pkg, userId, tag);
        mRealNotificationManager.cancel(blackTag, id);

        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mActiveNotifications) {
            notificationRecord.mActiveNotifications.remove(activeKey(blackTag, id));
        }
    }

    @Override
    public void cancelAllNotifications(String packageName, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return;
        }
        cancelAllForPackageInternal(pkg, userId);
    }

    private void cancelAllForPackageInternal(String pkg, int userId) {
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        List<NotificationRecord.ActiveNotification> toCancel;
        synchronized (notificationRecord.mActiveNotifications) {
            toCancel = new ArrayList<>(notificationRecord.mActiveNotifications.values());
            notificationRecord.mActiveNotifications.clear();
        }
        for (NotificationRecord.ActiveNotification active : toCancel) {
            try {
                mRealNotificationManager.cancel(active.blackTag, active.id);
            } catch (Throwable ignored) {
            }
        }
        synchronized (notificationRecord.mIds) {
            for (Integer legacyId : notificationRecord.mIds) {
                try {
                    mRealNotificationManager.cancel(legacyId);
                } catch (Throwable ignored) {
                }
            }
            notificationRecord.mIds.clear();
        }
        // Also cancel any active system notifications for this (pkg, userId) that predate this server process.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                String scopePrefix = getTagScopePrefix(pkg, userId);
                StatusBarNotification[] activeSbns = mRealNotificationManager.getActiveNotifications();
                if (activeSbns != null) {
                    for (StatusBarNotification sbn : activeSbns) {
                        if (sbn == null) continue;
                        String sbnTag = sbn.getTag();
                        if (matchesTagScope(sbnTag, scopePrefix)) {
                            mRealNotificationManager.cancel(sbnTag, sbn.getId());
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "cancelAllForPackageInternal active scan failed: " + t.getMessage());
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void ensureHostChannelGroupExists(String blackGroupId, String origGroupId, int userId) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (mRealNotificationManager.getNotificationChannelGroup(blackGroupId) != null) {
                    return;
                }
            } else {
                List<NotificationChannelGroup> groups = mRealNotificationManager.getNotificationChannelGroups();
                if (groups != null) {
                    for (NotificationChannelGroup g : groups) {
                        if (g != null && blackGroupId.equals(g.getId())) {
                            return;
                        }
                    }
                }
            }
            CharSequence label = !TextUtils.isEmpty(origGroupId)
                    ? origGroupId
                    : ("Space " + (userId + 1));
            mRealNotificationManager.createNotificationChannelGroup(new NotificationChannelGroup(blackGroupId, label));
        } catch (Throwable t) {
            Log.w(TAG, "ensureHostChannelGroupExists failed for " + blackGroupId + ": " + t.getMessage());
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private NotificationChannel copyChannelWithOriginalId(NotificationChannel real, String origId) {
        NotificationChannel copy = new NotificationChannel(origId, real.getName(), real.getImportance());
        copy.setDescription(real.getDescription());
        copy.setShowBadge(real.canShowBadge());
        if (!TextUtils.isEmpty(real.getGroup())) {
            copy.setGroup(getRealGroupId(real.getGroup()));
        }
        return copy;
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void handleNotificationChannel(String pkg, NotificationChannel notificationChannel, int userId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String blackChannelId = getBlackChannelId(pkg, channelId, userId);
        channelContext._set_mId(blackChannelId);

        String group = notificationChannel.getGroup();
        if (!TextUtils.isEmpty(group)) {
            notificationChannel.setGroup(getBlackGroupId(pkg, group, userId));
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void resetNotificationChannel(NotificationChannel notificationChannel, String origGroupId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String realChannelId = getRealChannelId(channelId);
        channelContext._set_mId(realChannelId);
        notificationChannel.setGroup(origGroupId);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void resetNotificationGroup(NotificationChannelGroup notificationChannelGroup) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String realGroupId = getRealGroupId(groupId);
        groupContext._set_mId(realGroupId);

        List<NotificationChannel> notificationChannels = groupContext.mChannels();
        if (notificationChannels != null) {
            for (NotificationChannel notificationChannel : notificationChannels) {
                resetNotificationChannel(notificationChannel, realGroupId);
            }
        }
    }

    @SuppressLint("NewApi")
    public void deletePackageNotification(String packageName, int userId) {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        cancelAllForPackageInternal(packageName, userId);
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        if (BuildCompat.isOreo()) {
            synchronized (notificationRecord.mNotificationChannelGroups) {
                for (NotificationChannelGroup value : notificationRecord.mNotificationChannelGroups.values()) {
                    mRealNotificationManager.deleteNotificationChannelGroup(getBlackGroupId(packageName, value.getId(), userId));
                }
            }
            synchronized (notificationRecord.mNotificationChannels) {
                for (NotificationChannel value : notificationRecord.mNotificationChannels.values()) {
                    mRealNotificationManager.deleteNotificationChannel(getBlackChannelId(packageName, value.getId(), userId));
                }
            }
            // Also purge persisted system channels/groups for this (packageName, userId) even if cache was cold.
            try {
                String chSuffix = getChannelSuffix(packageName, userId);
                List<NotificationChannel> realChannels = mRealNotificationManager.getNotificationChannels();
                if (realChannels != null) {
                    for (NotificationChannel ch : realChannels) {
                        if (ch != null && ch.getId() != null && ch.getId().endsWith(chSuffix)) {
                            mRealNotificationManager.deleteNotificationChannel(ch.getId());
                        }
                    }
                }
                String grSuffix = getGroupSuffix(packageName, userId);
                List<NotificationChannelGroup> realGroups = mRealNotificationManager.getNotificationChannelGroups();
                if (realGroups != null) {
                    for (NotificationChannelGroup g : realGroups) {
                        if (g != null && g.getId() != null && g.getId().endsWith(grSuffix)) {
                            mRealNotificationManager.deleteNotificationChannelGroup(g.getId());
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "deletePackageNotification persisted purge failed: " + t.getMessage());
            }
        }
        removeNotificationRecord(packageName, userId);
    }

    private static String activeKey(String blackTag, int id) {
        return id + "\0" + (blackTag != null ? blackTag : "");
    }

    public static String getTagScopePrefix(String pkg, int userId) {
        return TAG_PREFIX + userId + ":" + pkg;
    }

    public static String getBlackTag(String pkg, int userId, String origTag) {
        String prefix = getTagScopePrefix(pkg, userId);
        if (origTag == null) {
            return prefix;
        }
        return prefix + ":" + origTag;
    }

    public static boolean matchesTagScope(String blackTag, String scopePrefix) {
        if (blackTag == null || scopePrefix == null) {
            return false;
        }
        return blackTag.equals(scopePrefix) || blackTag.startsWith(scopePrefix + ":");
    }

    public static String extractOriginalTag(String blackTag, String scopePrefix) {
        if (blackTag == null || scopePrefix == null || blackTag.equals(scopePrefix)) {
            return null;
        }
        if (blackTag.startsWith(scopePrefix + ":")) {
            return blackTag.substring(scopePrefix.length() + 1);
        }
        return blackTag;
    }

    private static String getChannelSuffix(String pkg, int userId) {
        return CHANNEL_BLACK + pkg + "-" + userId;
    }

    private static String getGroupSuffix(String pkg, int userId) {
        return GROUP_BLACK + pkg + "-" + userId;
    }

    private String getBlackChannelId(String pkg, String channelId, int userId) {
        if (channelId == null || channelId.contains(CHANNEL_BLACK)) {
            return channelId;
        }
        return channelId + getChannelSuffix(pkg, userId);
    }

    private String getLegacyBlackChannelId(String channelId, int userId) {
        if (channelId == null || channelId.contains(CHANNEL_BLACK)) {
            return channelId;
        }
        return channelId + CHANNEL_BLACK + userId;
    }

    public static String getRealChannelId(String channelId) {
        if (channelId == null) {
            return null;
        }
        int idx = channelId.indexOf(CHANNEL_BLACK);
        if (idx < 0) {
            return channelId;
        }
        return channelId.substring(0, idx);
    }

    private String getBlackGroupId(String pkg, String groupId, int userId) {
        if (groupId == null || groupId.contains(GROUP_BLACK)) {
            return groupId;
        }
        return groupId + getGroupSuffix(pkg, userId);
    }

    public static String getRealGroupId(String groupId) {
        if (groupId == null) {
            return null;
        }
        int idx = groupId.indexOf(GROUP_BLACK);
        if (idx < 0) {
            return groupId;
        }
        return groupId.substring(0, idx);
    }

    public static int getNotificationId(int userId, int notificationId, String packageName) {
        return (packageName + userId + notificationId).hashCode();
    }
}
