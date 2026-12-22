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

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class BNotificationManagerService extends IBNotificationManagerService.Stub implements ISystemService {
    private final static BNotificationManagerService sService = new BNotificationManagerService();
    public static final String CHANNEL_BLACK = "@black-";
    public static final String GROUP_BLACK = "@black-group-";
    private static final String DEFAULT_FGS_CHANNEL_ID = "musespace_proxy_fgs_channel";

    private static volatile Method sSanitizeInServerMethod;
    private static volatile boolean sSanitizeInServerChecked;

    private NotificationChannelManager mNotificationChannelManager;
    private final NotificationPresence presence;

    public BNotificationManagerService() { this(new NotificationPresence()); }
    BNotificationManagerService(NotificationPresence presence) { this.presence = presence; }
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
        ProcessRecord process = caller(userId);
        if (!BuildCompat.isOreo() || channelId == null || process == null) return null;
        String origId = getRealChannelId(channelId);
        if (origId == null || origId.isEmpty()) return null;
        // Android returns a parcel copy. Preserve sound, vibration and user choices,
        // and translate only the scoped identifiers back to the guest.
        NotificationChannel channel = resolveOrMigrateRealChannel(process.getPackageName(), origId, userId);
        if (channel != null) resetNotificationChannel(channel);
        return channel;
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public List<NotificationChannel> getNotificationChannels(String packageName, int userId) {
        List<NotificationChannel> result = new ArrayList<>();
        ProcessRecord process = caller(userId);
        if (!BuildCompat.isOreo() || process == null || !process.getPackageName().equals(packageName)) return result;
        List<NotificationChannel> channels = mRealNotificationManager.getNotificationChannels();
        if (channels == null) return result;
        String suffix = CHANNEL_BLACK + userId;
        String pkgScopedSuffix = CHANNEL_BLACK + packageName + "-" + userId;
        Set<String> seen = new HashSet<>();
        for (NotificationChannel c : channels) {
            if (c == null || c.getId() == null) continue;
            String realId = c.getId();
            if (!realId.endsWith(suffix) && !realId.endsWith(pkgScopedSuffix)) continue;
            String origId = getRealChannelId(realId);
            if (!seen.add(origId)) continue;
            NotificationChannel resolved = resolveOrMigrateRealChannel(packageName, origId, userId);
            NotificationChannel out = resolved != null ? resolved : c;
            resetNotificationChannel(out);
            result.add(out);
        }
        return result;
    }

    @Override
    public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName, int userId) throws RemoteException {
        ProcessRecord process = caller(userId);
        if (process == null || !process.getPackageName().equals(packageName)) return new ArrayList<>();
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            return new ArrayList<>(notificationRecord.mNotificationChannelGroups.values());
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannel(NotificationChannel notificationChannel, int userId) {
        if (notificationChannel == null) return;
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || userId < 0 || processByPid.userId != userId)
            return;
        String pkg = processByPid.getPackageName();
        String origId = getRealChannelId(notificationChannel.getId());
        String origGroup = getRealGroupId(notificationChannel.getGroup());
        if (BuildCompat.isOreo()) {
            if (origGroup != null && !origGroup.isEmpty()) {
                ensureOrMigrateHostChannelGroup(pkg, origGroup, getBlackGroupId(origGroup, userId), userId);
            }
            if (origId != null && !origId.isEmpty()) {
                resolveOrMigrateRealChannel(pkg, origId, userId);
            }
        }
        handleNotificationChannel(notificationChannel, userId);
        try {
            try {
                mRealNotificationManager.createNotificationChannel(notificationChannel);
            } catch (IllegalArgumentException missingGroup) {
                notificationChannel.setGroup(null);
                mRealNotificationManager.createNotificationChannel(notificationChannel);
            }
        } finally {
            resetNotificationChannel(notificationChannel);
            if (origGroup != null) {
                notificationChannel.setGroup(origGroup);
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void deleteNotificationChannel(String channelId, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || userId < 0 || processByPid.userId != userId)
            return;
        if (channelId != null) {
            String origId = getRealChannelId(channelId);
            String pkg = processByPid.getPackageName();
            mRealNotificationManager.deleteNotificationChannel(getBlackChannelId(origId, userId));
            if (pkg != null && !pkg.isEmpty()) {
                mRealNotificationManager.deleteNotificationChannel(origId + CHANNEL_BLACK + pkg + "-" + userId);
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public void createNotificationChannelGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        if (notificationChannelGroup == null) return;
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || userId < 0 || processByPid.userId != userId)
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
        if (groupId == null) return;
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null || userId < 0 || processByPid.userId != userId)
            return;
        String pkg = processByPid.getPackageName();
        String origGroupId = getRealGroupId(groupId);
        NotificationRecord notificationRecord = getNotificationRecord(pkg, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.remove(origGroupId);
        }
        mRealNotificationManager.deleteNotificationChannelGroup(getBlackGroupId(origGroupId, userId));
        if (pkg != null && !pkg.isEmpty()) {
            mRealNotificationManager.deleteNotificationChannelGroup(origGroupId + GROUP_BLACK + pkg + "-" + userId);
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
        if (process == null || notification == null) return;
        NotificationChecks.Submission observation = NotificationChecks.received(userId);
        String pkg = process.getPackageName();
        try {
            if (Build.VERSION.SDK_INT >= 24 && !mRealNotificationManager.areNotificationsEnabled()) {
                record(Event.app_blocked,userId);
                return;
            }
            if (Build.VERSION.SDK_INT >= 26 && !prepareChannel(pkg, notification, userId, observation)) return;
        } catch (RuntimeException | LinkageError failure) {
            record(Event.channel_failed,userId);
            return;
        }
        try {
            String key = NotificationRoute.tag(pkg, userId, tag);
            sanitizeNotificationInServer(notification, pkg);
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
            if (Build.VERSION.SDK_INT >= 23)
                presence.schedule(this,mRealNotificationManager,state,row,observation,userId);
        } catch (RuntimeException | LinkageError failure) {
            record(Event.submit_failed,userId);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.O)
    public synchronized String ensureForegroundChannel(String channelId, int userId) throws RemoteException {
        if (!BuildCompat.isOreo()) {
            return channelId;
        }
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (process == null || userId < 0 || process.userId != userId) {
            return null;
        }
        String origId = (channelId == null || channelId.isEmpty())
                ? DEFAULT_FGS_CHANNEL_ID
                : getRealChannelId(channelId);
        if (origId == null || origId.isEmpty()) {
            origId = DEFAULT_FGS_CHANNEL_ID;
        }
        String blackId = getBlackChannelId(origId, userId);
        NotificationChannel existing = resolveOrMigrateRealChannel(process.getPackageName(), origId, userId);
        if (existing != null) {
            return existing.getId();
        }
        NotificationChannel fgsChannel = new NotificationChannel(
                blackId,
                "Space " + (userId + 1) + " Foreground Service",
                2 /* NotificationManager.IMPORTANCE_LOW */
        );
        fgsChannel.setShowBadge(false);
        muteChannelQuietly(fgsChannel);
        mRealNotificationManager.createNotificationChannel(fgsChannel);
        return blackId;
    }

    @TargetApi(26)
    private boolean prepareChannel(String pkg, Notification notification, int userId, NotificationChecks.Submission observation) {
        NotificationOContext fields = BRNotificationO.get(notification);
        String raw = notification.getChannelId();
        if (raw != null && !raw.isEmpty()) {
            String origId = getRealChannelId(raw);
            String id = getBlackChannelId(origId, userId);
            NotificationChannel channel = resolveOrMigrateRealChannel(pkg, origId, userId);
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
            if (isChannelBlocked(channel)) { record(Event.channel_blocked,userId); return false; }
            if (fields._check_mChannelId() == null) { record(Event.channel_failed,userId); return false; }
            String resolvedId = channel.getId();
            fields._set_mChannelId(resolvedId);
            if (!resolvedId.equals(notification.getChannelId())) { record(Event.channel_failed,userId); return false; }
        }
        if (fields._check_mGroupKey() != null && fields.mGroupKey() != null)
            fields._set_mGroupKey(getBlackGroupId(getRealGroupId(fields.mGroupKey()), userId));
        return true;
    }

    @TargetApi(26)
    private NotificationChannel resolveOrMigrateRealChannel(String pkg, String origChannelId, int userId) {
        if (origChannelId == null || origChannelId.isEmpty()) {
            return null;
        }
        String blackId = getBlackChannelId(origChannelId, userId);
        NotificationChannel current = mRealNotificationManager.getNotificationChannel(blackId);
        if (pkg != null && !pkg.isEmpty()) {
            String pkgScopedId = origChannelId + CHANNEL_BLACK + pkg + "-" + userId;
            NotificationChannel pkgScoped = mRealNotificationManager.getNotificationChannel(pkgScopedId);
            if (current != null) {
                // Older builds could leave both IDs installed. Android does not tell us which
                // settings were changed most recently. Keep the current ID by default, but
                // respect a block on either ID (including its live Android group). Do not copy
                // the block to the other channel, delete either ID, or write user preferences.
                return pkgScoped != null && isChannelBlocked(pkgScoped) && !isChannelBlocked(current)
                        ? pkgScoped : current;
            }
            if (pkgScoped != null) {
                String origGroup = getRealGroupId(pkgScoped.getGroup());
                String targetGroup = (origGroup != null && !origGroup.isEmpty())
                        ? getBlackGroupId(origGroup, userId)
                        : null;
                boolean legacyGroupWasBlocked = false;
                if (targetGroup != null) {
                    legacyGroupWasBlocked = ensureOrMigrateHostChannelGroup(
                            pkg, origGroup, targetGroup, userId);
                }
                NotificationChannel migrated = cloneChannelPreservingSettings(pkgScoped, blackId, targetGroup);
                if (legacyGroupWasBlocked) {
                    setChannelImportanceQuietly(migrated, NotificationManager.IMPORTANCE_NONE);
                }
                try {
                    mRealNotificationManager.createNotificationChannel(migrated);
                } catch (IllegalArgumentException missingGroup) {
                    migrated.setGroup(null);
                    mRealNotificationManager.createNotificationChannel(migrated);
                }
                NotificationChannel persisted = mRealNotificationManager.getNotificationChannel(blackId);
                if (persisted != null) {
                    try {
                        mRealNotificationManager.deleteNotificationChannel(pkgScopedId);
                    } catch (Throwable ignored) {
                    }
                    return persisted;
                }
                return migrated;
            }
        }
        return current;
    }

    @TargetApi(26)
    private boolean ensureOrMigrateHostChannelGroup(
            String pkg, String origGroup, String targetBlackGroupId, int userId) {
        if (origGroup == null || origGroup.isEmpty() || targetBlackGroupId == null) {
            return false;
        }
        boolean legacyBlocked = false;
        CharSequence groupLabel = origGroup;
        try {
            if (pkg != null && !pkg.isEmpty()) {
                String legacyGroupId = origGroup + GROUP_BLACK + pkg + "-" + userId;
                NotificationChannelGroup legacyGroup =
                        mRealNotificationManager.getNotificationChannelGroup(legacyGroupId);
                if (legacyGroup != null && legacyGroupId.equals(legacyGroup.getId())) {
                    if (Build.VERSION.SDK_INT >= 28 && legacyGroup.isBlocked()) {
                        legacyBlocked = true;
                    }
                    try {
                        Method getName = NotificationChannelGroup.class.getMethod("getName");
                        Object nameObj = getName.invoke(legacyGroup);
                        if (nameObj instanceof CharSequence && ((CharSequence) nameObj).length() > 0) {
                            groupLabel = (CharSequence) nameObj;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            NotificationChannelGroup existingTarget =
                    mRealNotificationManager.getNotificationChannelGroup(targetBlackGroupId);
            if (existingTarget == null) {
                Constructor<NotificationChannelGroup> ctor =
                        NotificationChannelGroup.class.getConstructor(String.class, CharSequence.class);
                NotificationChannelGroup created = ctor.newInstance(targetBlackGroupId, groupLabel);
                mRealNotificationManager.createNotificationChannelGroup(created);
            }
        } catch (Throwable ignored) {
        }
        return legacyBlocked;
    }

    @TargetApi(26)
    private static NotificationChannel cloneChannelPreservingSettings(
            NotificationChannel src, String targetId, String targetGroupId) {
        if (src == null) {
            return null;
        }
        Object parcel = null;
        Method recycleMethod = null;
        try {
            Class<?> parcelClass = Class.forName("android.os.Parcel");
            Class<?> creatorInterface = Class.forName("android.os.Parcelable$Creator");
            Method obtain = parcelClass.getMethod("obtain");
            recycleMethod = parcelClass.getMethod("recycle");
            Method setDataPosition = parcelClass.getMethod("setDataPosition", int.class);
            Method writeToParcel = NotificationChannel.class.getMethod("writeToParcel", parcelClass, int.class);
            Field creatorField = NotificationChannel.class.getField("CREATOR");
            Object creator = creatorField.get(null);
            Method createFromParcel = creatorInterface.getMethod("createFromParcel", parcelClass);
            createFromParcel.setAccessible(true);

            parcel = obtain.invoke(null);
            writeToParcel.invoke(src, parcel, 0);
            setDataPosition.invoke(parcel, 0);
            NotificationChannel cloned = (NotificationChannel) createFromParcel.invoke(creator, parcel);
            if (cloned != null) {
                BRNotificationChannel.get(cloned)._set_mId(targetId);
                try {
                    Field groupField = NotificationChannel.class.getDeclaredField("mGroup");
                    groupField.setAccessible(true);
                    groupField.set(cloned, targetGroupId);
                } catch (Throwable t) {
                    cloned.setGroup(targetGroupId);
                }
                if (targetId != null && targetId.equals(cloned.getId())) {
                    return cloned;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (parcel != null && recycleMethod != null) {
                try {
                    recycleMethod.invoke(parcel);
                } catch (Throwable ignored) {
                }
            }
        }
        NotificationChannel copy = new NotificationChannel(targetId, src.getName(), src.getImportance());
        copy.setDescription(src.getDescription());
        copy.setShowBadge(src.canShowBadge());
        if (targetGroupId != null) {
            copy.setGroup(targetGroupId);
        }
        return copy;
    }

    private static void setChannelImportanceQuietly(NotificationChannel channel, int importance) {
        if (channel == null) {
            return;
        }
        try {
            Method setImportance = NotificationChannel.class.getMethod("setImportance", int.class);
            setImportance.invoke(channel, importance);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Field impField = NotificationChannel.class.getDeclaredField("mImportance");
            impField.setAccessible(true);
            impField.setInt(channel, importance);
        } catch (Throwable ignored) {
        }
    }

    private static void muteChannelQuietly(NotificationChannel channel) {
        try {
            Class<?> audioAttrs = Class.forName("android.media.AudioAttributes");
            Class<?> uriClass = Class.forName("android.net.Uri");
            Method setSound = NotificationChannel.class.getMethod("setSound", uriClass, audioAttrs);
            setSound.invoke(channel, null, null);
            Method enableVib = NotificationChannel.class.getMethod("enableVibration", boolean.class);
            enableVib.invoke(channel, false);
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeNotificationInServer(Notification notification, String pkg) {
        if (notification == null) {
            return;
        }
        try {
            Method m = sSanitizeInServerMethod;
            if (!sSanitizeInServerChecked) {
                sSanitizeInServerChecked = true;
                try {
                    Class<?> helper = Class.forName("top.niunaijun.blackbox.utils.NotificationIconHelper");
                    m = helper.getMethod("sanitizeInServer", Notification.class, String.class);
                    sSanitizeInServerMethod = m;
                } catch (Throwable ignored) {
                }
            }
            if (m != null) {
                m.invoke(null, notification, pkg);
            }
        } catch (Throwable ignored) {
        }
    }

    @TargetApi(26)
    private boolean isChannelBlocked(NotificationChannel channel) {
        if (channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return true;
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
                        && !BlackBoxCore.getHostPkg().equals(smallIcon.getResPackage())
                        && !"android".equals(smallIcon.getResPackage()))) {
                    Icon replacement = Icon.createWithResource(BlackBoxCore.getHostPkg(), hostIconRes);
                    Field field = Notification.class.getDeclaredField("mSmallIcon");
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
        if (userId < 0 || pkg == null || pkg.isEmpty()) return;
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
        String channelId = getRealChannelId(channelContext.mId());
        String blackChannelId = getBlackChannelId(channelId, userId);
        channelContext._set_mId(blackChannelId);

        String group = getRealGroupId(notificationChannel.getGroup());
        notificationChannel.setGroup(getBlackGroupId(group, userId));
    }

    private void resetNotificationChannel(NotificationChannel notificationChannel) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String realChannelId = getRealChannelId(channelId);
        channelContext._set_mId(realChannelId);
        notificationChannel.setGroup(getRealGroupId(notificationChannel.getGroup()));
    }

    private void handleNotificationGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = getRealGroupId(groupContext.mId());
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

    public static String getRealChannelId(String channelId) {
        if (channelId == null || !channelId.contains(CHANNEL_BLACK)) {
            return channelId;
        }
        return channelId.substring(0, channelId.indexOf(CHANNEL_BLACK));
    }

    private String getBlackGroupId(String groupId, int userId) {
        if (groupId == null || groupId.endsWith(GROUP_BLACK + userId))
            return groupId;
        return groupId + GROUP_BLACK + userId;
    }

    public static String getRealGroupId(String groupId) {
        if (groupId == null || !groupId.contains(GROUP_BLACK))
            return groupId;
        return groupId.substring(0, groupId.indexOf(GROUP_BLACK));
    }
}
