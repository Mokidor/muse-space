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
import android.os.Parcel;
import android.os.RemoteException;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    private static final String DEFAULT_FGS_CHANNEL_ID = "musespace_proxy_fgs_channel";

    private static volatile Field sChannelGroupField;
    private static volatile boolean sChannelGroupFieldChecked;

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
        String origId = getRealChannelId(channelId);
        if (TextUtils.isEmpty(origId)) {
            return null;
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        if (BuildCompat.isOreo()) {
            NotificationChannel real = getOrMigrateRealChannel(pkg, channelId, userId);
            synchronized (notificationRecord.mNotificationChannels) {
                if (real != null) {
                    NotificationChannel copy = copyChannelWithOriginalId(real, origId);
                    notificationRecord.mNotificationChannels.put(origId, copy);
                    return copy;
                }
                notificationRecord.mNotificationChannels.remove(origId);
                return null;
            }
        }
        synchronized (notificationRecord.mNotificationChannels) {
            return notificationRecord.mNotificationChannels.get(origId);
        }
    }

    @Override
    public List<NotificationChannel> getNotificationChannels(String packageName, int userId) throws RemoteException {
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return new ArrayList<>();
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        if (BuildCompat.isOreo()) {
            List<NotificationChannel> realChannels = mRealNotificationManager.getNotificationChannels();
            if (realChannels != null) {
                String expectedScopedAfterBlack = pkg + "-" + userId;
                String expectedLegacyAfterBlack = String.valueOf(userId);
                String userTail = "-" + userId;
                Map<String, NotificationChannel> scopedForPkg = new LinkedHashMap<>();
                Map<String, NotificationChannel> legacyForUser = new LinkedHashMap<>();
                Set<String> scopedOrigIdsInUser = new HashSet<>();

                for (NotificationChannel real : realChannels) {
                    if (real == null) {
                        continue;
                    }
                    String realId = real.getId();
                    if (realId == null) {
                        continue;
                    }
                    int blackIdx = realId.indexOf(CHANNEL_BLACK);
                    if (blackIdx <= 0) {
                        continue;
                    }
                    String origId = realId.substring(0, blackIdx);
                    String afterBlack = realId.substring(blackIdx + CHANNEL_BLACK.length());
                    if (afterBlack.equals(expectedScopedAfterBlack)) {
                        scopedForPkg.put(origId, real);
                        scopedOrigIdsInUser.add(origId);
                    } else if (afterBlack.equals(expectedLegacyAfterBlack)) {
                        legacyForUser.put(origId, real);
                    } else if (afterBlack.endsWith(userTail) && afterBlack.length() > userTail.length()) {
                        scopedOrigIdsInUser.add(origId);
                    }
                }

                synchronized (notificationRecord.mNotificationChannels) {
                    Set<String> knownCachedOrigIds = new HashSet<>(notificationRecord.mNotificationChannels.keySet());
                    Map<String, NotificationChannel> refreshed = new LinkedHashMap<>();
                    for (Map.Entry<String, NotificationChannel> entry : scopedForPkg.entrySet()) {
                        NotificationChannel copy = copyChannelWithOriginalId(entry.getValue(), entry.getKey());
                        if (copy != null) {
                            refreshed.put(entry.getKey(), copy);
                        }
                    }
                    for (Map.Entry<String, NotificationChannel> entry : legacyForUser.entrySet()) {
                        String origId = entry.getKey();
                        if (!refreshed.containsKey(origId)
                                && (knownCachedOrigIds.contains(origId) || !scopedOrigIdsInUser.contains(origId))) {
                            NotificationChannel copy = copyChannelWithOriginalId(entry.getValue(), origId);
                            if (copy != null) {
                                refreshed.put(origId, copy);
                            }
                        }
                    }
                    notificationRecord.mNotificationChannels.clear();
                    notificationRecord.mNotificationChannels.putAll(refreshed);
                    return new ArrayList<>(refreshed.values());
                }
            }
        }
        synchronized (notificationRecord.mNotificationChannels) {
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
                Set<String> referencedGroups = new HashSet<>();
                String channelSuffix = getChannelSuffix(pkg, userId);
                for (NotificationChannel channel : mRealNotificationManager.getNotificationChannels()) {
                    if (channel != null && channel.getId() != null
                            && channel.getId().endsWith(channelSuffix)
                            && !TextUtils.isEmpty(channel.getGroup())) {
                        referencedGroups.add(channel.getGroup());
                    }
                }
                List<NotificationChannelGroup> realGroups = mRealNotificationManager.getNotificationChannelGroups();
                if (realGroups != null) {
                    for (NotificationChannelGroup real : realGroups) {
                        if (real != null && real.getId() != null
                                && (real.getId().endsWith(groupSuffix) || referencedGroups.contains(real.getId()))) {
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
        String rawId = notificationChannel.getId();
        String origId = getRealChannelId(rawId);
        if (TextUtils.isEmpty(origId)) {
            return;
        }
        String rawGroupId = notificationChannel.getGroup();
        String origGroupId = !TextUtils.isEmpty(rawGroupId) ? getRealGroupId(rawGroupId) : null;
        String blackChannelId = getBlackChannelId(pkg, origId, userId);

        // Migrate any legacy @black-<userId> channel BEFORE registering the app's channel definition
        // so Android preserves existing user mute/importance/sound settings instead of resetting them.
        NotificationChannel existing = null;
        if (BuildCompat.isOreo()) {
            existing = getOrMigrateRealChannel(pkg, rawId, userId);
            if (existing != null && !blackChannelId.equals(existing.getId())) {
                // Migration was deferred. Do not replace the still-valid legacy channel with
                // a fresh app definition that would discard its user-controlled settings.
                NotificationRecord record = getNotificationRecord(pkg, userId);
                synchronized (record.mNotificationChannels) {
                    record.mNotificationChannels.put(origId, copyChannelWithOriginalId(existing, origId));
                }
                return;
            }
        }

        handleNotificationChannel(pkg, notificationChannel, userId);
        boolean retainExistingGroup = existing != null && !TextUtils.isEmpty(existing.getGroup());
        if (retainExistingGroup) {
            setChannelGroupDirect(notificationChannel, existing.getGroup());
        }

        // Ensure referenced NotificationChannelGroup exists in host NotificationManager before
        // creating the channel; otherwise Android throws IllegalArgumentException.
        String mappedGroupId = notificationChannel.getGroup();
        if (!retainExistingGroup && !TextUtils.isEmpty(mappedGroupId)) {
            ensureHostChannelGroupExists(mappedGroupId, origGroupId, userId);
        }

        try {
            mRealNotificationManager.createNotificationChannel(notificationChannel);
        } catch (IllegalArgumentException e) {
            if (retainExistingGroup) {
                // Never remove/recreate a persisted group to make an update succeed: doing
                // so could undo the user's system-level group block.
                Log.w(TAG, "Keeping existing channel/group after update failure: " + e.getMessage());
                resetNotificationChannel(notificationChannel, origGroupId);
                return;
            }
            Log.w(TAG, "createNotificationChannel failed with group=" + mappedGroupId
                    + ", retrying without group: " + e.getMessage());
            setChannelGroupDirect(notificationChannel, null);
            mRealNotificationManager.createNotificationChannel(notificationChannel);
        }

        resetNotificationChannel(notificationChannel, origGroupId);

        NotificationChannel toCache = notificationChannel;
        if (BuildCompat.isOreo()) {
            NotificationChannel persisted = mRealNotificationManager.getNotificationChannel(blackChannelId);
            if (persisted != null) {
                NotificationChannel copy = copyChannelWithOriginalId(persisted, origId);
                if (copy != null) {
                    toCache = copy;
                }
            }
        }
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            notificationRecord.mNotificationChannels.put(origId, toCache);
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
        String origGroupId = getRealGroupId(groupId);
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.remove(origGroupId);
        }
        // Migrated channels can still belong to the shared legacy system group. Delete
        // only this package's scoped members, never that group or another package's channels.
        String channelSuffix = getChannelSuffix(pkg, userId);
        for (NotificationChannel channel : mRealNotificationManager.getNotificationChannels()) {
            if (channel != null && channel.getId() != null
                    && channel.getId().endsWith(channelSuffix)
                    && origGroupId.equals(getRealGroupId(channel.getGroup()))) {
                mRealNotificationManager.deleteNotificationChannel(channel.getId());
                synchronized (notificationRecord.mNotificationChannels) {
                    notificationRecord.mNotificationChannels.remove(getRealChannelId(channel.getId()));
                }
            }
        }
        mRealNotificationManager.deleteNotificationChannelGroup(getBlackGroupId(pkg, origGroupId, userId));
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
                boolean usedDefault = false;
                String rawId = notificationOContext.mChannelId();
                String origChannelId = TextUtils.isEmpty(rawId)
                        ? null
                        : getRealChannelId(rawId);
                if (TextUtils.isEmpty(origChannelId)) {
                    origChannelId = DEFAULT_CHANNEL_ID;
                    usedDefault = true;
                }
                String blackChannelId = getBlackChannelId(pkg, origChannelId, userId);
                // Ensure channel exists (migrating legacy @black-<userId> losslessly if present)
                // so Android never drops it or resets user mute settings.
                NotificationChannel existing = getOrMigrateRealChannel(
                        pkg,
                        usedDefault ? origChannelId : rawId,
                        userId
                );
                if (existing == null) {
                    NotificationChannel fallback = new NotificationChannel(
                            blackChannelId,
                            "Space " + (userId + 1) + " Notifications",
                            NotificationManager.IMPORTANCE_HIGH
                    );
                    fallback.setShowBadge(true);
                    fallback.enableVibration(true);
                    mRealNotificationManager.createNotificationChannel(fallback);
                } else {
                    blackChannelId = existing.getId();
                }
                notificationOContext._set_mChannelId(blackChannelId);
            }

            if (notificationOContext._check_mGroupKey() != null) {
                String origGroupKey = notificationOContext.mGroupKey();
                if (!TextUtils.isEmpty(origGroupKey)) {
                    String normalizedGroupKey = getRealGroupId(origGroupKey);
                    if (!TextUtils.isEmpty(normalizedGroupKey)) {
                        String blackGroupId = getBlackGroupId(pkg, normalizedGroupKey, userId);
                        notificationOContext._set_mGroupKey(blackGroupId);
                    }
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

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public String ensureForegroundChannel(String packageName, String channelId, int userId) throws RemoteException {
        if (!BuildCompat.isOreo()) {
            return channelId;
        }
        String pkg = resolvePackageName(packageName, userId);
        if (pkg == null) {
            return null;
        }
        boolean usedDefault = false;
        String origId = TextUtils.isEmpty(channelId)
                ? null
                : getRealChannelId(channelId);
        if (TextUtils.isEmpty(origId)) {
            origId = DEFAULT_FGS_CHANNEL_ID;
            usedDefault = true;
        }
        String blackChannelId = getBlackChannelId(pkg, origId, userId);
        NotificationChannel real = getOrMigrateRealChannel(
                pkg,
                usedDefault ? origId : channelId,
                userId
        );
        if (real == null) {
            try {
                NotificationChannel fgsChannel = new NotificationChannel(
                        blackChannelId,
                        "App Foreground Service",
                        NotificationManager.IMPORTANCE_LOW
                );
                fgsChannel.setSound(null, null);
                fgsChannel.enableVibration(false);
                fgsChannel.setShowBadge(false);
                mRealNotificationManager.createNotificationChannel(fgsChannel);
            } catch (Throwable t) {
                Log.w(TAG, "ensureForegroundChannel create failed for " + blackChannelId + ": " + t.getMessage());
            }
        }
        if (real != null) {
            blackChannelId = real.getId();
        }
        try {
            NotificationChannel verified = mRealNotificationManager.getNotificationChannel(blackChannelId);
            if (verified != null) {
                NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
                synchronized (notificationRecord.mNotificationChannels) {
                    NotificationChannel copy = copyChannelWithOriginalId(verified, origId);
                    if (copy != null) {
                        notificationRecord.mNotificationChannels.put(origId, copy);
                    }
                }
                return blackChannelId;
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureForegroundChannel verify failed for " + blackChannelId + ": " + t.getMessage());
        }
        return null;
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
    private NotificationChannel getOrMigrateRealChannel(String pkg, String rawChannelId, int userId) {
        if (!BuildCompat.isOreo() || mRealNotificationManager == null
                || TextUtils.isEmpty(pkg) || TextUtils.isEmpty(rawChannelId)) {
            return null;
        }
        String origId = getRealChannelId(rawChannelId);
        if (TextUtils.isEmpty(origId)) {
            return null;
        }
        String blackChannelId = getBlackChannelId(pkg, origId, userId);
        NotificationChannel real = mRealNotificationManager.getNotificationChannel(blackChannelId);
        if (real != null) {
            return real;
        }

        String legacyChannelId = getLegacyBlackChannelId(origId, userId);
        NotificationChannel legacy = mRealNotificationManager.getNotificationChannel(legacyChannelId);
        if (legacy == null && rawChannelId.contains(CHANNEL_BLACK)
                && !rawChannelId.equals(blackChannelId)
                && !rawChannelId.equals(legacyChannelId)) {
            legacy = mRealNotificationManager.getNotificationChannel(rawChannelId);
        }
        if (legacy == null) {
            return null;
        }

        // A group's blocked state is separate from channel importance and cannot be set
        // by an app through the public API. Keep the existing system group, including for
        // currently unblocked groups, so a concurrent or later user toggle still applies.
        // A new scoped group (or an ungrouped retry) would silently opt out of that choice.
        String targetGroup = legacy.getGroup();
        NotificationChannel migrated = cloneChannelWithIdAndGroup(legacy, blackChannelId, targetGroup);
        if (migrated != null) {
            try {
                mRealNotificationManager.createNotificationChannel(migrated);
            } catch (Throwable t) {
                Log.w(TAG, "Migrating legacy channel " + legacy.getId() + " -> " + blackChannelId
                        + " failed, retrying field clone with the same group: " + t.getMessage());
                try {
                    NotificationChannel fallback = cloneChannelFieldsFallback(legacy, blackChannelId, targetGroup);
                    mRealNotificationManager.createNotificationChannel(fallback);
                } catch (Throwable fallbackError) {
                    Log.w(TAG, "Deferring legacy channel migration for " + blackChannelId
                            + ": " + fallbackError.getMessage());
                }
            }
        }

        // Do not recreate a missing legacy group: its former blocked state is unknown.
        // If migration fails (including a disappearing group), keep using the real legacy
        // channel instead of allowing callers to create a fresh HIGH/LOW default channel.
        // Leave legacy channels/groups intact for other apps and active notifications.
        NotificationChannel created = mRealNotificationManager.getNotificationChannel(blackChannelId);
        return created != null ? created : legacy;
    }

    @TargetApi(Build.VERSION_CODES.O)
    private static void setChannelGroupDirect(NotificationChannel channel, String targetGroupId) {
        try {
            if (!sChannelGroupFieldChecked) {
                try {
                    Field f = NotificationChannel.class.getDeclaredField("mGroup");
                    f.setAccessible(true);
                    sChannelGroupField = f;
                } catch (Throwable ignored) {
                }
                sChannelGroupFieldChecked = true;
            }
            Field groupField = sChannelGroupField;
            if (groupField != null) {
                groupField.set(channel, targetGroupId);
                return;
            }
        } catch (Throwable ignored) {
        }
        channel.setGroup(targetGroupId);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private NotificationChannel cloneChannelWithIdAndGroup(
            NotificationChannel src,
            String targetId,
            String targetGroupId) {
        if (src == null) {
            return null;
        }
        NotificationChannel copy = null;
        Parcel parcel = null;
        try {
            parcel = Parcel.obtain();
            src.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            copy = NotificationChannel.CREATOR.createFromParcel(parcel);
        } catch (Throwable t) {
            Log.w(TAG, "Parcel clone of NotificationChannel failed, falling back to field copy: " + t.getMessage());
        } finally {
            if (parcel != null) {
                parcel.recycle();
            }
        }
        if (copy != null) {
            try {
                BRNotificationChannel.get(copy)._set_mId(targetId);
                setChannelGroupDirect(copy, targetGroupId);
                if (TextUtils.equals(targetId, copy.getId())) {
                    return copy;
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to update id/group on Parcel-cloned NotificationChannel, falling back: " + t.getMessage());
            }
        }
        return cloneChannelFieldsFallback(src, targetId, targetGroupId);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private NotificationChannel cloneChannelFieldsFallback(
            NotificationChannel src,
            String targetId,
            String targetGroupId) {
        NotificationChannel copy = new NotificationChannel(targetId, src.getName(), src.getImportance());
        copy.setDescription(src.getDescription());
        copy.setSound(src.getSound(), src.getAudioAttributes());
        // Apply vibration pattern before enableVibration so non-empty patterns cannot re-enable vibration
        // when src.shouldVibrate() is false.
        copy.setVibrationPattern(src.getVibrationPattern());
        copy.enableVibration(src.shouldVibrate());
        copy.setLightColor(src.getLightColor());
        copy.enableLights(src.shouldShowLights());
        copy.setLockscreenVisibility(src.getLockscreenVisibility());
        copy.setBypassDnd(src.canBypassDnd());
        copy.setShowBadge(src.canShowBadge());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            copy.setAllowBubbles(src.canBubble());
        }
        setChannelGroupDirect(copy, targetGroupId);
        return copy;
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
        if (real == null) {
            return null;
        }
        String origGroupId = !TextUtils.isEmpty(real.getGroup()) ? getRealGroupId(real.getGroup()) : null;
        return cloneChannelWithIdAndGroup(real, origId, origGroupId);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void handleNotificationChannel(String pkg, NotificationChannel notificationChannel, int userId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = getRealChannelId(channelContext.mId());
        String blackChannelId = getBlackChannelId(pkg, channelId, userId);
        channelContext._set_mId(blackChannelId);

        String group = notificationChannel.getGroup();
        if (!TextUtils.isEmpty(group)) {
            String origGroup = getRealGroupId(group);
            setChannelGroupDirect(
                    notificationChannel,
                    !TextUtils.isEmpty(origGroup) ? getBlackGroupId(pkg, origGroup, userId) : null
            );
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void resetNotificationChannel(NotificationChannel notificationChannel, String origGroupId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String realChannelId = getRealChannelId(channelId);
        channelContext._set_mId(realChannelId);
        setChannelGroupDirect(notificationChannel, origGroupId);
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
