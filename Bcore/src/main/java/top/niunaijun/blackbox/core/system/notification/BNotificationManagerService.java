package top.niunaijun.blackbox.core.system.notification;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Binder;
import android.os.Build;
import android.os.RemoteException;
import android.util.Pair;
import android.service.notification.StatusBarNotification;
import static top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;
import static top.niunaijun.blackbox.core.system.notification.NotificationChecks.record;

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
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class BNotificationManagerService extends IBNotificationManagerService.Stub implements ISystemService {
    private final static BNotificationManagerService sService = new BNotificationManagerService();
    public static final String CHANNEL_BLACK = "@black-";
    public static final String GROUP_BLACK = "@black-group-";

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

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public NotificationChannel getNotificationChannel(String channelId, int userId) throws RemoteException {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || processByPid.userId != userId)
            return null;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            NotificationChannel cached = notificationRecord.mNotificationChannels.get(channelId);
            if (cached != null) {
                return cached;
            }
            // After a reboot, the in-memory map is empty even though Android persisted the channel.
            if (BuildCompat.isOreo() && channelId != null) {
                NotificationChannel real = mRealNotificationManager.getNotificationChannel(getBlackChannelId(channelId, userId));
                if (real != null) {
                    NotificationChannel copy = new NotificationChannel(channelId, real.getName(), real.getImportance());
                    copy.setDescription(real.getDescription());
                    copy.setShowBadge(real.canShowBadge());
                    notificationRecord.mNotificationChannels.put(channelId, copy);
                    return copy;
                }
            }
            return null;
        }
    }

    @Override
    public List<NotificationChannel> getNotificationChannels(String packageName, int userId) throws RemoteException {
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            if (notificationRecord.mNotificationChannels.isEmpty() && BuildCompat.isOreo()) {
                String suffix = CHANNEL_BLACK + userId;
                List<NotificationChannel> realChannels = mRealNotificationManager.getNotificationChannels();
                if (realChannels != null) {
                    for (NotificationChannel real : realChannels) {
                        if (real != null && real.getId() != null && real.getId().endsWith(suffix)) {
                            String origId = getRealChannelId(real.getId());
                            NotificationChannel copy = new NotificationChannel(origId, real.getName(), real.getImportance());
                            copy.setDescription(real.getDescription());
                            copy.setShowBadge(real.canShowBadge());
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
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            return new ArrayList<>(notificationRecord.mNotificationChannelGroups.values());
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannel(NotificationChannel notificationChannel, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || processByPid.userId != userId)
            return;
        handleNotificationChannel(notificationChannel, userId);
        mRealNotificationManager.createNotificationChannel(notificationChannel);

        resetNotificationChannel(notificationChannel);
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            notificationRecord.mNotificationChannels.put(notificationChannel.getId(), notificationChannel);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void deleteNotificationChannel(String channelId, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || processByPid.userId != userId)
            return;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            NotificationChannel remove = notificationRecord.mNotificationChannels.remove(channelId);
            if (remove != null) {
                String blackChannelId = getBlackChannelId(remove.getId(), userId);
                mRealNotificationManager.deleteNotificationChannel(blackChannelId);
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannelGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || processByPid.userId != userId)
            return;
        handleNotificationGroup(notificationChannelGroup, userId);
        mRealNotificationManager.createNotificationChannelGroup(notificationChannelGroup);

        resetNotificationGroup(notificationChannelGroup);
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.put(notificationChannelGroup.getId(), notificationChannelGroup);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void deleteNotificationChannelGroup(String groupId, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || processByPid.userId != userId)
            return;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            NotificationChannelGroup remove = notificationRecord.mNotificationChannelGroups.remove(groupId);
            if (remove != null) {
                String blackGroupId = getBlackGroupId(remove.getId(), userId);
                mRealNotificationManager.deleteNotificationChannelGroup(blackGroupId);
            }
        }
    }

    private ProcessRecord caller(int userId) {
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (process == null || userId < 0 || process.userId != userId) {
            record(Event.unknown_caller);
            return null;
        }
        return process;
    }

    @Override
    public synchronized void enqueueNotificationWithTag(int id, String tag, Notification notification, int userId) {
        ProcessRecord process = caller(userId);
        if (process == null) return;
        NotificationChecks.Submission observation = NotificationChecks.received(userId);
        String pkg = process.getPackageName();
        try {
            if (Build.VERSION.SDK_INT >= 24 && !mRealNotificationManager.areNotificationsEnabled()) {
                record(Event.app_blocked,userId);
                return;
            }
            if (Build.VERSION.SDK_INT >= 26 && !prepareChannel(notification, userId, observation)) return;
        } catch (RuntimeException | LinkageError failure) {
            record(Event.channel_failed,userId);
            return;
        }
        try {
            String key = NotificationRoute.tag(pkg, userId, tag);
            sanitizeSmallIcon(notification);
            mRealNotificationManager.notify(key, id, notification);
            NotificationRecord state = getNotificationRecord(pkg, userId);
            Pair<String,Integer> row = Pair.create(key,id);
            state.recent.remove(row);
            state.recent.add(row);
            if (Build.VERSION.SDK_INT >= 23 && state.recent.size() > 256)
                state.recent.remove(state.recent.iterator().next());
            // Android accepting a notification is not proof of display.
            state.timing.remove(row);
            state.timing.put(row,observation);
            if (state.timing.size() > 256) state.timing.remove(state.timing.keySet().iterator().next());
            observation.submitted(userId);
        } catch (RuntimeException | LinkageError failure) {
            record(Event.submit_failed,userId);
        }
    }

    @TargetApi(26)
    private boolean prepareChannel(Notification notification, int userId, NotificationChecks.Submission observation) {
        NotificationOContext fields = BRNotificationO.get(notification);
        String raw = notification.getChannelId();
        if (raw != null && !raw.isEmpty()) {
            String id = getBlackChannelId(raw,userId);
            NotificationChannel channel = mRealNotificationManager.getNotificationChannel(id);
            if (channel == null) {
                // Preserve existing fallback and user settings. A disabled channel
                // is never replaced or routed into another one.
                NotificationChannel fallback = new NotificationChannel(id,
                        "Space " + (userId + 1) + " Notifications", NotificationManager.IMPORTANCE_HIGH);
                fallback.setShowBadge(true);
                mRealNotificationManager.createNotificationChannel(fallback);
                channel = mRealNotificationManager.getNotificationChannel(id);
            }
            if (channel == null) { record(Event.channel_failed,userId); return false; }
            observation.importance = channel.getImportance();
            if (observation.importance == NotificationManager.IMPORTANCE_NONE ||
                    groupBlocked(channel)) { record(Event.channel_blocked,userId); return false; }
            if (fields._check_mChannelId() == null) { record(Event.channel_failed,userId); return false; }
            fields._set_mChannelId(id);
            if (!id.equals(notification.getChannelId())) { record(Event.channel_failed,userId); return false; }
        }
        if (fields._check_mGroupKey() != null && fields.mGroupKey() != null)
            fields._set_mGroupKey(getBlackGroupId(fields.mGroupKey(), userId));
        return true;
    }

    private boolean groupBlocked(NotificationChannel channel) {
        if (Build.VERSION.SDK_INT < 28 || channel.getGroup() == null) return false;
        NotificationChannelGroup group = mRealNotificationManager.getNotificationChannelGroup(channel.getGroup());
        return group != null && group.isBlocked();
    }

    private void sanitizeSmallIcon(Notification notification) {
        if (notification == null) {
            return;
        }
        try {
            int hostIconRes = BlackBoxCore.getContext().getApplicationInfo().icon;
            if (hostIconRes == 0) {
                hostIconRes = android.R.drawable.ic_dialog_info;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Icon smallIcon = notification.getSmallIcon();
                if (smallIcon == null
                        || (smallIcon.getType() == Icon.TYPE_RESOURCE
                        && !BlackBoxCore.getHostPkg().equals(smallIcon.getResPackage()))) {
                    Icon replacement = Icon.createWithResource(BlackBoxCore.getHostPkg(), hostIconRes);
                    java.lang.reflect.Field field = Notification.class.getDeclaredField("mSmallIcon");
                    field.setAccessible(true);
                    field.set(notification, replacement);
                }
            }
            notification.icon = hostIconRes;
        } catch (Throwable ignored) {
        }
    }

    @Override
    public synchronized void cancelNotificationWithTag(int id, String tag, int userId) {
        ProcessRecord process = caller(userId);
        if (process == null) return;
        String pkg = process.getPackageName();
        try {
            String key = NotificationRoute.tag(pkg,userId,tag);
            mRealNotificationManager.cancel(key,id);
            NotificationRecord state = getNotificationRecord(pkg,userId);
            Pair<String,Integer> row = Pair.create(key,id);
            boolean submittedHere = state.recent.remove(row);
            NotificationChecks.Submission observation = state.timing.remove(row);
            if (submittedHere && observation != null) observation.cancelled(userId);
            else record(submittedHere ? Event.cancel_after_submit : Event.cancelled,userId);
        } catch (RuntimeException failure) { record(Event.cancel_failed,userId); }
    }

    @Override
    public synchronized void cancelAllForCaller(int userId) {
        ProcessRecord process = caller(userId);
        if (process != null) clearRows(process.getPackageName(),userId);
    }

    public synchronized void clearRows(String pkg, int userId) {
        if (userId < 0) return;
        String prefix = NotificationRoute.prefix(pkg,userId);
        NotificationRecord state = getNotificationRecord(pkg,userId);
        boolean failed = false;
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                for (StatusBarNotification row : mRealNotificationManager.getActiveNotifications()) {
                    String key = row.getTag();
                    if (key != null && key.startsWith(prefix))
                        state.recent.add(Pair.create(key,row.getId()));
                }
            } catch (RuntimeException unavailable) { failed = true; }
        }
        for (java.util.Iterator<Pair<String,Integer>> it = state.recent.iterator(); it.hasNext();) {
            Pair<String,Integer> row = it.next();
            try {
                mRealNotificationManager.cancel(row.first,row.second);
                state.timing.remove(row);
                it.remove();
            } catch (RuntimeException failure) { failed = true; }
        }
        record(failed ? Event.cancel_failed : Event.cleared,userId);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void handleNotificationChannel(NotificationChannel notificationChannel, int userId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String blackChannelId = getBlackChannelId(channelId, userId);
        channelContext._set_mId(blackChannelId);

        notificationChannel.setGroup(getBlackGroupId(notificationChannel.getGroup(), userId));
    }

    private void resetNotificationChannel(NotificationChannel notificationChannel) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String realChannelId = getRealChannelId(channelId);
        channelContext._set_mId(realChannelId);
    }

    private void handleNotificationGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String blackGroupId = getBlackGroupId(groupId, userId);
        groupContext._set_mId(blackGroupId);

        List<NotificationChannel> notificationChannels = groupContext.mChannels();
        if (notificationChannels != null) {
            for (NotificationChannel notificationChannel : notificationChannels) {
                createNotificationChannel(notificationChannel, userId);
            }
        }
    }

    private void resetNotificationGroup(NotificationChannelGroup notificationChannelGroup) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String realGroupId = getRealGroupId(groupId);
        groupContext._set_mId(realGroupId);

        List<NotificationChannel> notificationChannels = groupContext.mChannels();
        if (notificationChannels != null) {
            for (NotificationChannel notificationChannel : notificationChannels) {
                resetNotificationChannel(notificationChannel);
            }
        }
    }

    @SuppressLint("NewApi")
    public synchronized void deletePackageNotification(String packageName, int userId) {
        if (userId < 0) return;
        clearRows(packageName,userId);
        // Channels are persistent Android user preferences. A guest process
        // exiting must not erase a user's settings or other processes' rows.
        removeNotificationRecord(packageName, userId);
    }

    private String getBlackChannelId(String channelId, int userId) {
        if (channelId == null || channelId.endsWith(CHANNEL_BLACK + userId)) {
            return channelId;
        }
        return channelId + CHANNEL_BLACK + userId;
    }

    private String getRealChannelId(String channelId) {
        if (channelId == null || !channelId.contains(CHANNEL_BLACK)) {
            return channelId;
        }
        return channelId.substring(0,channelId.lastIndexOf(CHANNEL_BLACK));
    }

    private String getBlackGroupId(String groupId, int userId) {
        if (groupId == null || groupId.endsWith(GROUP_BLACK + userId))
            return groupId;
        return groupId + GROUP_BLACK + userId;
    }

    private String getRealGroupId(String groupId) {
        if (groupId == null || !groupId.contains(GROUP_BLACK))
            return groupId;
        return groupId.substring(0,groupId.lastIndexOf(GROUP_BLACK));
    }
}
