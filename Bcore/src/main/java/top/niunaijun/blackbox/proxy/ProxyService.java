package top.niunaijun.blackbox.proxy;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Process;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import black.android.app.BRNotificationManager;
import black.android.app.BRNotificationO;
import black.android.app.NotificationOContext;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.dispatcher.AppServiceDispatcher;
import top.niunaijun.blackbox.core.system.notification.BNotificationManagerService;
import top.niunaijun.blackbox.fake.frameworks.BNotificationManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.NotificationIconHelper;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class ProxyService extends Service {
    public static final String TAG = "StubService";
    public static final String ACTION_KEEP_ALIVE = "com.local.musespace.KEEP_ALIVE";
    public static final String EXTRA_REQUIRE_FOREGROUND = "_B_|_require_foreground_";

    private static final String FGS_CHANNEL_ID = "musespace_proxy_fgs_channel";
    private static final String FGS_CHANNEL_NAME = "App Foreground Service";
    private static final String LOCAL_FALLBACK_CHANNEL_SUFFIX = ".blackbox_fgs";
    private static final String PLACEHOLDER_KEY = "__placeholder__";
    private static final String LEGACY_DEFAULT_KEY = "tok:0";

    private static volatile WeakReference<ProxyService> sActiveInstance;

    private final Binder mKeepAliveBinder = new Binder();
    private final Object mFgsLock = new Object();
    private final LinkedHashMap<String, FgsEntry> mFgsEntries = new LinkedHashMap<>();
    private boolean mPlaceholderActive = false;
    @Nullable
    private String mCurrentPrimaryKey = null;
    private int mCurrentPrimaryScopedId = 0;
    private int mCurrentCombinedFgsType = -1;

    private static final class FgsEntry {
        final String key;
        @Nullable
        ComponentName component;
        @Nullable
        IBinder token;
        int guestId;
        @Nullable
        Notification rawNotification;
        int requestedFgsType;
        final String secondaryTag;
        boolean postedAsSecondary;

        FgsEntry(String key, @Nullable ComponentName component, @Nullable IBinder token,
                 int guestId, @Nullable Notification rawNotification, int requestedFgsType) {
            this.key = key;
            this.component = component;
            this.token = token;
            this.guestId = guestId;
            this.rawNotification = rawNotification;
            this.requestedFgsType = requestedFgsType;
            this.secondaryTag = "fgs:" + key;
            this.postedAsSecondary = false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sActiveInstance = new WeakReference<>(this);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        sActiveInstance = new WeakReference<>(this);
        if (intent != null && ACTION_KEEP_ALIVE.equals(intent.getAction())) {
            if (!BActivityThread.currentActivityThread().isInit()) {
                return null;
            }
            if (top.niunaijun.blackbox.SpaceTrace.enabled()) {
                top.niunaijun.blackbox.entity.AppConfig config = BActivityThread.getAppConfig();
                if (config == null || !"com.facebook.aura".equals(config.packageName)
                        || !config.packageName.equals(config.processName)
                        || config.userId != intent.getIntExtra("keep_user", -1)
                        || config.bpid != intent.getIntExtra("keep_slot", -1)) return null;
            }
            return mKeepAliveBinder;
        }
        return AppServiceDispatcher.get().onBind(intent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        sActiveInstance = new WeakReference<>(this);
        if (intent != null && intent.getBooleanExtra(EXTRA_REQUIRE_FOREGROUND, false)) {
            promotePlaceholderIfNeeded();
        }
        if (intent != null && intent.hasExtra("_B_|_P_target_")) {
            intent.setExtrasClassLoader(getClassLoader());
            ProxyPendingRecord pending = ProxyPendingRecord.create(intent);
            if (pending.mTarget != null) {
                BlackBoxCore.getBActivityManager().startService(pending.mTarget, null, false, pending.mUserId);
            }
            return START_NOT_STICKY;
        }
        AppServiceDispatcher.get().onStartCommand(intent, flags, startId);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        WeakReference<ProxyService> ref = sActiveInstance;
        if (ref != null && ref.get() == this) {
            sActiveInstance = null;
        }
        clearAllForegroundStateOnDestroy();
        super.onDestroy();
        AppServiceDispatcher.get().onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        AppServiceDispatcher.get().onConfigurationChanged(newConfig);
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        AppServiceDispatcher.get().onLowMemory();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        AppServiceDispatcher.get().onTrimMemory(level);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (intent != null && ACTION_KEEP_ALIVE.equals(intent.getAction())) {
            return false;
        }
        AppServiceDispatcher.get().onUnbind(intent);
        return false;
    }

    public static boolean promoteToForeground(@Nullable ComponentName component, @Nullable IBinder token,
                                              int id, @Nullable Notification notification, int requestedFgsType) {
        WeakReference<ProxyService> ref = sActiveInstance;
        ProxyService service = ref != null ? ref.get() : null;
        if (service == null) {
            return false;
        }
        return service.promoteInternal(component, token, id, notification, requestedFgsType);
    }

    public static boolean promoteToForeground(int id, @Nullable Notification notification, int requestedFgsType) {
        return promoteToForeground(null, null, id, notification, requestedFgsType);
    }

    public static boolean demoteFromForeground(@Nullable ComponentName component, @Nullable IBinder token,
                                               boolean removeNotification) {
        WeakReference<ProxyService> ref = sActiveInstance;
        ProxyService service = ref != null ? ref.get() : null;
        if (service == null) {
            return false;
        }
        return service.demoteInternal(component, token, removeNotification);
    }

    public static boolean demoteFromForeground(boolean removeNotification) {
        return demoteFromForeground(null, null, removeNotification);
    }

    public static void onVirtualServiceDestroyed(@Nullable ComponentName component, @Nullable IBinder token) {
        WeakReference<ProxyService> ref = sActiveInstance;
        ProxyService service = ref != null ? ref.get() : null;
        if (service == null) {
            return;
        }
        service.demoteInternal(component, token, true);
    }

    private void clearAllForegroundStateOnDestroy() {
        List<FgsEntry> toCancel = new ArrayList<>();
        synchronized (mFgsLock) {
            for (FgsEntry entry : mFgsEntries.values()) {
                if (entry.postedAsSecondary) {
                    toCancel.add(entry);
                }
            }
            mFgsEntries.clear();
            mCurrentPrimaryKey = null;
            mCurrentPrimaryScopedId = 0;
            mCurrentCombinedFgsType = -1;
            mPlaceholderActive = false;
        }
        for (FgsEntry entry : toCancel) {
            cancelSecondaryNotificationQuietly(entry.guestId, entry.secondaryTag);
        }
    }

    private void promotePlaceholderIfNeeded() {
        synchronized (mFgsLock) {
            if (!mFgsEntries.isEmpty() || mPlaceholderActive) {
                return;
            }
            int fgsId = computeScopedFgsId(PLACEHOLDER_KEY, 0);
            Notification safeNotif = prepareForegroundNotification(null);
            int safeType = resolvePlaceholderForegroundServiceType();
            if (callSystemStartForeground(fgsId, safeNotif, safeType)) {
                mPlaceholderActive = true;
                mCurrentPrimaryKey = null;
                mCurrentPrimaryScopedId = fgsId;
                mCurrentCombinedFgsType = -1;
            }
        }
    }

    private int resolvePlaceholderForegroundServiceType() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return resolveSafeForegroundServiceTypeApi34(0);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return resolveSafeForegroundServiceTypeApi30(0);
        }
        return 0;
    }

    @Nullable
    private String findExistingKeyLocked(@Nullable ComponentName component, @Nullable IBinder token) {
        if (token != null) {
            for (FgsEntry entry : mFgsEntries.values()) {
                if (entry.token == token || token.equals(entry.token)) {
                    if (entry.component == null && component != null) {
                        entry.component = component;
                    }
                    return entry.key;
                }
            }
        }
        if (component != null) {
            for (FgsEntry entry : mFgsEntries.values()) {
                if (component.equals(entry.component)) {
                    if (entry.token == null) {
                        if (token != null) {
                            entry.token = token;
                        }
                        return entry.key;
                    }
                    if (token == null) {
                        return entry.key;
                    }
                }
            }
        }
        if (component == null && token == null && mFgsEntries.containsKey(LEGACY_DEFAULT_KEY)) {
            return LEGACY_DEFAULT_KEY;
        }
        return null;
    }

    private String findOrResolveKeyLocked(@Nullable ComponentName component, @Nullable IBinder token) {
        String existing = findExistingKeyLocked(component, token);
        if (existing != null) {
            return existing;
        }
        String baseKey = component != null
                ? component.flattenToString()
                : ("tok:" + System.identityHashCode(token));
        if (!mFgsEntries.containsKey(baseKey)) {
            return baseKey;
        }
        String candidate = baseKey + "#" + System.identityHashCode(token);
        int suffix = 1;
        while (mFgsEntries.containsKey(candidate)) {
            candidate = baseKey + "#" + System.identityHashCode(token) + "_" + (suffix++);
        }
        return candidate;
    }

    private boolean promoteInternal(@Nullable ComponentName component, @Nullable IBinder token,
                                    int id, @Nullable Notification notification, int requestedFgsType) {
        synchronized (mFgsLock) {
            String key = findOrResolveKeyLocked(component, token);
            FgsEntry existing = mFgsEntries.get(key);
            boolean isNew = (existing == null);
            FgsEntry prevSnapshot = null;
            boolean cancelledOldSecondary = false;
            Notification clonedNotif = cloneNotification(notification);
            if (existing != null) {
                prevSnapshot = new FgsEntry(existing.key, existing.component, existing.token,
                        existing.guestId, existing.rawNotification, existing.requestedFgsType);
                prevSnapshot.postedAsSecondary = existing.postedAsSecondary;
                if (existing.postedAsSecondary && existing.guestId != id) {
                    cancelSecondaryNotificationQuietly(existing.guestId, existing.secondaryTag);
                    existing.postedAsSecondary = false;
                    cancelledOldSecondary = true;
                }
                if (component != null) {
                    existing.component = component;
                }
                if (token != null) {
                    existing.token = token;
                }
                existing.guestId = id;
                existing.rawNotification = clonedNotif;
                existing.requestedFgsType = requestedFgsType;
            } else {
                existing = new FgsEntry(key, component, token, id, clonedNotif, requestedFgsType);
                mFgsEntries.put(key, existing);
            }
            boolean prevPlaceholder = mPlaceholderActive;
            mPlaceholderActive = false;

            if (!reconcileForegroundLocked(key)) {
                if (isNew) {
                    mFgsEntries.remove(key);
                    if (key.equals(mCurrentPrimaryKey)) {
                        mCurrentPrimaryKey = null;
                        mCurrentPrimaryScopedId = 0;
                        mCurrentCombinedFgsType = -1;
                    }
                } else if (prevSnapshot != null) {
                    existing.component = prevSnapshot.component;
                    existing.token = prevSnapshot.token;
                    existing.guestId = prevSnapshot.guestId;
                    existing.rawNotification = prevSnapshot.rawNotification;
                    existing.requestedFgsType = prevSnapshot.requestedFgsType;
                    existing.postedAsSecondary = !cancelledOldSecondary && prevSnapshot.postedAsSecondary;
                }
                mPlaceholderActive = prevPlaceholder;
                return false;
            }
            return true;
        }
    }

    private boolean demoteInternal(@Nullable ComponentName component, @Nullable IBinder token,
                                   boolean removeNotification) {
        synchronized (mFgsLock) {
            String key = findExistingKeyLocked(component, token);
            if (key == null) {
                if (!mFgsEntries.isEmpty()) {
                    // Non-foreground virtual service defensively calling stopForeground or destroying:
                    // must never disturb other active foreground services in this process.
                    return true;
                }
                if (mPlaceholderActive) {
                    mPlaceholderActive = false;
                    mCurrentPrimaryKey = null;
                    mCurrentPrimaryScopedId = 0;
                    mCurrentCombinedFgsType = -1;
                    stopSystemForeground(removeNotification);
                }
                return true;
            }

            FgsEntry removed = mFgsEntries.remove(key);
            if (removed == null) {
                return true;
            }
            boolean wasPrimary = removed.key.equals(mCurrentPrimaryKey);

            if (!mFgsEntries.isEmpty()) {
                if (removed.postedAsSecondary) {
                    if (removeNotification) {
                        cancelSecondaryNotificationQuietly(removed.guestId, removed.secondaryTag);
                    } else {
                        Notification detached = createDetachedNotification(removed.rawNotification);
                        if (detached != null) {
                            enqueueSecondaryNotificationQuietly(removed.guestId, removed.secondaryTag, detached);
                        }
                    }
                    removed.postedAsSecondary = false;
                } else if (wasPrimary && !removeNotification) {
                    Notification detached = createDetachedNotification(removed.rawNotification);
                    if (detached != null) {
                        enqueueSecondaryNotificationQuietly(removed.guestId, removed.secondaryTag, detached);
                    }
                }
                if (wasPrimary) {
                    mCurrentPrimaryKey = null;
                    mCurrentCombinedFgsType = -1;
                }
                // Seamlessly promote a remaining entry and/or refresh combined FGS types
                // without ever calling ProxyService.stopForeground().
                reconcileForegroundLocked(null);
                return true;
            }

            if (removed.postedAsSecondary) {
                if (removeNotification) {
                    cancelSecondaryNotificationQuietly(removed.guestId, removed.secondaryTag);
                } else {
                    Notification detached = createDetachedNotification(removed.rawNotification);
                    if (detached != null) {
                        enqueueSecondaryNotificationQuietly(removed.guestId, removed.secondaryTag, detached);
                    }
                }
                removed.postedAsSecondary = false;
            }
            mCurrentPrimaryKey = null;
            mCurrentPrimaryScopedId = 0;
            mCurrentCombinedFgsType = -1;
            mPlaceholderActive = false;
            stopSystemForeground(removeNotification);
            return true;
        }
    }

    private boolean reconcileForegroundLocked(@Nullable String updatedKey) {
        if (mFgsEntries.isEmpty()) {
            return false;
        }

        int combinedSafeType = computeCombinedSafeForegroundServiceTypeLocked();
        FgsEntry primaryEntry = selectPrimaryEntryLocked();
        int primaryScopedId = computeScopedFgsId(primaryEntry.key, primaryEntry.guestId);

        boolean primaryChanged = !primaryEntry.key.equals(mCurrentPrimaryKey);
        boolean primaryUpdated = primaryEntry.key.equals(updatedKey);
        boolean needsSystemStartForeground = primaryChanged
                || primaryUpdated
                || primaryScopedId != mCurrentPrimaryScopedId
                || combinedSafeType != mCurrentCombinedFgsType;

        if (needsSystemStartForeground) {
            boolean wasSecondary = primaryEntry.postedAsSecondary;
            if (wasSecondary) {
                cancelSecondaryNotificationQuietly(primaryEntry.guestId, primaryEntry.secondaryTag);
                primaryEntry.postedAsSecondary = false;
            }
            Notification safePrimaryNotif = prepareForegroundNotification(primaryEntry.rawNotification);
            if (!callSystemStartForeground(primaryScopedId, safePrimaryNotif, combinedSafeType)) {
                if (wasSecondary && primaryEntry.rawNotification != null) {
                    Notification restored = cloneNotification(primaryEntry.rawNotification);
                    if (restored != null
                            && enqueueSecondaryNotificationQuietly(
                                    primaryEntry.guestId, primaryEntry.secondaryTag, restored)) {
                        primaryEntry.postedAsSecondary = true;
                    }
                }
                return false;
            }
            mCurrentPrimaryKey = primaryEntry.key;
            mCurrentPrimaryScopedId = primaryScopedId;
            mCurrentCombinedFgsType = combinedSafeType;
        }

        for (FgsEntry entry : mFgsEntries.values()) {
            if (entry == primaryEntry) {
                continue;
            }
            if (!entry.postedAsSecondary || entry.key.equals(updatedKey)) {
                Notification secondaryNotif = cloneNotification(entry.rawNotification);
                if (secondaryNotif != null
                        && enqueueSecondaryNotificationQuietly(entry.guestId, entry.secondaryTag, secondaryNotif)) {
                    entry.postedAsSecondary = true;
                }
            }
        }
        return true;
    }

    private int computeCombinedSafeForegroundServiceTypeLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            int combined = 0;
            for (FgsEntry entry : mFgsEntries.values()) {
                combined |= resolveSafeForegroundServiceTypeApi34(entry.requestedFgsType);
            }
            return combined != 0 ? combined : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int combined = 0;
            for (FgsEntry entry : mFgsEntries.values()) {
                combined |= resolveSafeForegroundServiceTypeApi30(entry.requestedFgsType);
            }
            return combined;
        }
        return 0;
    }

    private FgsEntry selectPrimaryEntryLocked() {
        if (mCurrentPrimaryKey != null && mFgsEntries.containsKey(mCurrentPrimaryKey)) {
            return mFgsEntries.get(mCurrentPrimaryKey);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int mediaMask = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
            for (FgsEntry entry : mFgsEntries.values()) {
                if ((entry.requestedFgsType & mediaMask) != 0) {
                    return entry;
                }
            }
            for (FgsEntry entry : mFgsEntries.values()) {
                int resolved = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                        ? resolveSafeForegroundServiceTypeApi34(entry.requestedFgsType)
                        : resolveSafeForegroundServiceTypeApi30(entry.requestedFgsType);
                if ((resolved & mediaMask) != 0) {
                    return entry;
                }
            }
        }
        return mFgsEntries.values().iterator().next();
    }

    private int computeScopedFgsId(@Nullable String entryKey, int requestedId) {
        int userId = BActivityThread.getUserId();
        String appPkg = BActivityThread.getAppPackageName();
        int hash = Objects.hash(
                getClass().getName(),
                userId,
                appPkg != null ? appPkg : "",
                entryKey != null ? entryKey : "",
                requestedId
        );
        int mixed = hash ^ (hash >>> 16);
        int fgsId = 0x46470000 ^ (mixed & 0x0000FFFF);
        int daemonId = BlackBoxCore.getHostPkg().hashCode();
        if (fgsId == 0 || fgsId == daemonId) {
            fgsId ^= 0x00005A5A;
            if (fgsId == 0 || fgsId == daemonId) {
                fgsId = (daemonId == 0x46470001) ? 0x46470002 : 0x46470001;
            }
        }
        return fgsId;
    }

    private boolean callSystemStartForeground(int fgsId, Notification safeNotif, int combinedSafeType) {
        try {
            invokeStartForegroundWithTypeFallback(fgsId, safeNotif, combinedSafeType);
            return true;
        } catch (SecurityException se) {
            Slog.w(TAG, "callSystemStartForeground rejected for fgsId=" + fgsId + ": " + se.getMessage());
            return false;
        } catch (RuntimeException re) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                String localFallbackId = getLocalFallbackChannelId();
                Slog.w(TAG, "callSystemStartForeground failed (" + re.getClass().getSimpleName()
                        + ": " + re.getMessage() + "), retrying with fallback channel " + localFallbackId);
                try {
                    ensureLocalFallbackChannelDirect(localFallbackId);
                    Notification retryNotif = cloneNotification(safeNotif);
                    if (retryNotif == null) {
                        retryNotif = safeNotif;
                    }
                    applyChannelId(retryNotif, localFallbackId);
                    invokeStartForegroundWithTypeFallback(fgsId, retryNotif, combinedSafeType);
                    return true;
                } catch (Throwable retryErr) {
                    Slog.w(TAG, "callSystemStartForeground fallback retry failed for fgsId="
                            + fgsId + ": " + retryErr.getMessage());
                    return false;
                }
            }
            Slog.w(TAG, "callSystemStartForeground failed for fgsId=" + fgsId + ": " + re.getMessage());
            return false;
        } catch (Throwable t) {
            Slog.w(TAG, "callSystemStartForeground unexpected error for fgsId=" + fgsId + ": " + t.getMessage());
            return false;
        }
    }

    private void invokeStartForegroundWithTypeFallback(int fgsId, Notification safeNotif, int combinedSafeType) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            int safeType = combinedSafeType != 0
                    ? combinedSafeType
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            try {
                startForeground(fgsId, safeNotif, safeType);
            } catch (SecurityException se) {
                int micSpecial = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                if ((safeType & ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0
                        && safeType != micSpecial) {
                    Slog.w(TAG, "startForeground(type=" + safeType + ") rejected: " + se.getMessage()
                            + ", retrying with SPECIAL_USE|MICROPHONE");
                    try {
                        startForeground(fgsId, safeNotif, micSpecial);
                        return;
                    } catch (SecurityException se2) {
                        se = se2;
                    }
                }
                Slog.w(TAG, "startForeground(type=" + safeType + ") rejected: " + se.getMessage()
                        + ", falling back to SPECIAL_USE");
                if (safeType != ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) {
                    startForeground(fgsId, safeNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    throw se;
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (combinedSafeType != 0) {
                try {
                    startForeground(fgsId, safeNotif, combinedSafeType);
                } catch (SecurityException se) {
                    Slog.w(TAG, "startForeground(type=" + combinedSafeType
                            + ") rejected on API 30-33: " + se.getMessage());
                    startForeground(fgsId, safeNotif);
                }
            } else {
                startForeground(fgsId, safeNotif);
            }
        } else {
            startForeground(fgsId, safeNotif);
        }
    }

    private void stopSystemForeground(boolean removeNotification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(removeNotification ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
            } else {
                stopForeground(removeNotification);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "stopSystemForeground failed: " + t.getMessage());
        }
    }

    @Nullable
    private static Notification cloneNotification(@Nullable Notification notification) {
        if (notification == null) {
            return null;
        }
        try {
            return notification.clone();
        } catch (Throwable ignored) {
            return notification;
        }
    }

    @Nullable
    private static Notification createDetachedNotification(@Nullable Notification rawNotification) {
        Notification detached = cloneNotification(rawNotification);
        if (detached != null) {
            detached.flags &= ~(Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT);
        }
        return detached;
    }

    private static boolean enqueueSecondaryNotificationQuietly(int id, String tag, Notification notification) {
        try {
            BNotificationManager.get().enqueueNotificationWithTag(id, tag, notification);
            return true;
        } catch (Throwable t) {
            Slog.w(TAG, "enqueueSecondaryNotification failed for tag=" + tag + ": " + t.getMessage());
            return false;
        }
    }

    private static void cancelSecondaryNotificationQuietly(int id, String tag) {
        try {
            BNotificationManager.get().cancelNotificationWithTag(id, tag);
        } catch (Throwable t) {
            Slog.w(TAG, "cancelSecondaryNotification failed for tag=" + tag + ": " + t.getMessage());
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private int resolveSafeForegroundServiceTypeApi34(int requestedType) {
        if (requestedType == 0 || requestedType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST) {
            int safe = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (hasHostPermission(Manifest.permission.RECORD_AUDIO)) {
                safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            return safe;
        }
        int safe = 0;
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0
                && hasHostPermission(Manifest.permission.RECORD_AUDIO)) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0
                && hasHostPermission(Manifest.permission.CAMERA)) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) != 0
                && hasHostPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) != 0) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) != 0) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        }
        return safe != 0 ? safe : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private int resolveSafeForegroundServiceTypeApi30(int requestedType) {
        if (requestedType == 0 || requestedType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST) {
            return hasHostPermission(Manifest.permission.RECORD_AUDIO)
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    : 0;
        }
        int safe = 0;
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0
                && hasHostPermission(Manifest.permission.RECORD_AUDIO)) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0
                && hasHostPermission(Manifest.permission.CAMERA)) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) != 0) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || hasHostPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            }
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        }
        if ((requestedType & ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) != 0) {
            safe |= ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        }
        return safe;
    }

    private boolean hasHostPermission(String permission) {
        try {
            return checkPermission(permission, Process.myPid(), BlackBoxCore.getHostUid())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private Notification prepareForegroundNotification(@Nullable Notification orig) {
        int hostIconRes = getApplicationInfo().icon;
        if (hostIconRes == 0) {
            hostIconRes = android.R.drawable.ic_dialog_info;
        }
        if (orig == null) {
            String channelId = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? ensureHostChannel(null)
                    : FGS_CHANNEL_ID;
            return new NotificationCompat.Builder(getApplicationContext(), channelId)
                    .setContentTitle("Muse Space")
                    .setContentText("Service active")
                    .setSmallIcon(hostIconRes)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setOngoing(true)
                    .build();
        }
        Notification safeNotif = cloneNotification(orig);
        if (safeNotif == null) {
            safeNotif = orig;
        }
        String appPkg = BActivityThread.getAppPackageName();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                NotificationOContext oCtx = BRNotificationO.get(safeNotif);
                if (oCtx._check_mChannelId() != null) {
                    String realChannelId = ensureHostChannel(oCtx.mChannelId());
                    oCtx._set_mChannelId(realChannelId);
                }
                if (oCtx._check_mGroupKey() != null) {
                    String origGroupKey = oCtx.mGroupKey();
                    if (origGroupKey != null && !origGroupKey.isEmpty()
                            && !origGroupKey.contains(BNotificationManagerService.GROUP_BLACK)
                            && appPkg != null && !appPkg.isEmpty()) {
                        oCtx._set_mGroupKey(origGroupKey + BNotificationManagerService.GROUP_BLACK
                                + appPkg + "-" + BActivityThread.getUserId());
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Context appCtx = BActivityThread.getApplication();
        NotificationIconHelper.sanitizeInClient(appCtx, safeNotif);
        NotificationIconHelper.sanitizeInServer(safeNotif, appPkg);
        return safeNotif;
    }

    private String getHostPackageSafe() {
        String pkg = null;
        try {
            pkg = getPackageName();
        } catch (Throwable ignored) {
        }
        if (pkg == null || pkg.isEmpty()) {
            pkg = BlackBoxCore.getHostPkg();
        }
        return pkg != null ? pkg : "";
    }

    private String getLocalFallbackChannelId() {
        return getHostPackageSafe() + LOCAL_FALLBACK_CHANNEL_SUFFIX;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private static void applyChannelId(@Nullable Notification notif, String channelId) {
        if (notif == null || channelId == null) {
            return;
        }
        try {
            NotificationOContext oCtx = BRNotificationO.get(notif);
            if (oCtx._check_mChannelId() != null) {
                oCtx._set_mChannelId(channelId);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Reflector.with(notif).field("mChannelId").set(channelId);
        } catch (Throwable ignored) {
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private String ensureHostChannel(@Nullable String origChannelId) {
        String localFallbackId = getLocalFallbackChannelId();
        String hostChannelId = null;
        try {
            hostChannelId = BNotificationManager.get().ensureForegroundChannel(origChannelId);
        } catch (Throwable t) {
            Slog.w(TAG, "ensureForegroundChannel IPC failed for " + origChannelId + ": " + t.getMessage());
        }
        if (hostChannelId != null && !hostChannelId.isEmpty()) {
            Boolean exists = queryHostChannelExistsDirect(hostChannelId);
            if (!Boolean.FALSE.equals(exists)) {
                return hostChannelId;
            }
            Slog.w(TAG, "Host channel missing in system NMS: " + hostChannelId
                    + ", falling back to " + localFallbackId);
        }
        ensureLocalFallbackChannelDirect(localFallbackId);
        return localFallbackId;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void ensureLocalFallbackChannelDirect(String localFallbackId) {
        try {
            if (Boolean.TRUE.equals(queryHostChannelExistsDirect(localFallbackId))) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(
                    localFallbackId,
                    FGS_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);

            Object rawNm = getDirectSystemNotificationManager();
            if (rawNm != null) {
                String hostPkg = getHostPackageSafe();
                Object slice = ParceledListSliceCompat.create(
                        new ArrayList<>(Collections.singletonList(channel)));
                if (slice != null && invokeCreateNotificationChannelsDirect(rawNm, hostPkg, slice)) {
                    return;
                }
            }
            // If INotificationManagerProxy has not been injected yet (cold start),
            // NotificationManager calls go straight to the real system service.
            IInterface sService = BRNotificationManager.get().sService();
            if (sService == null || !Proxy.isProxyClass(sService.getClass())) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.createNotificationChannel(channel);
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "ensureLocalFallbackChannelDirect failed for " + localFallbackId + ": " + t.getMessage());
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Nullable
    private Boolean queryHostChannelExistsDirect(@Nullable String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return Boolean.FALSE;
        }
        Object rawNm = getDirectSystemNotificationManager();
        if (rawNm == null) {
            return null;
        }
        String hostPkg = getHostPackageSafe();
        int hostUserId = BlackBoxCore.getHostUserId();
        try {
            Method m4 = null;
            Method m2 = null;
            Method m5 = null;
            for (Method m : collectCandidateMethods(
                    rawNm, "android.app.INotificationManager", "getNotificationChannel")) {
                Class<?>[] params = m.getParameterTypes();
                if (m4 == null && params.length == 4
                        && params[0] == String.class
                        && params[1] == int.class
                        && params[2] == String.class
                        && params[3] == String.class) {
                    m4 = m;
                } else if (m2 == null && params.length == 2
                        && params[0] == String.class
                        && params[1] == String.class) {
                    m2 = m;
                } else if (m5 == null && params.length == 5
                        && params[0] == String.class
                        && params[1] == int.class
                        && params[2] == String.class
                        && params[3] == String.class
                        && params[4] == String.class) {
                    m5 = m;
                }
            }
            Object ch;
            if (m4 != null) {
                setAccessibleQuietly(m4);
                ch = m4.invoke(rawNm, hostPkg, hostUserId, hostPkg, channelId);
            } else if (m2 != null) {
                setAccessibleQuietly(m2);
                ch = m2.invoke(rawNm, hostPkg, channelId);
            } else if (m5 != null) {
                setAccessibleQuietly(m5);
                ch = m5.invoke(rawNm, hostPkg, hostUserId, hostPkg, channelId, null);
            } else {
                return null;
            }
            return ch != null ? Boolean.TRUE : Boolean.FALSE;
        } catch (Throwable t) {
            Slog.w(TAG, "queryHostChannelExistsDirect failed for " + channelId + ": " + t.getMessage());
            return null;
        }
    }

    private static boolean invokeCreateNotificationChannelsDirect(Object rawNm, String hostPkg, Object slice) {
        try {
            for (Method m : collectCandidateMethods(
                    rawNm, "android.app.INotificationManager", "createNotificationChannels")) {
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 2
                        && params[0] == String.class
                        && params[1].isAssignableFrom(slice.getClass())) {
                    setAccessibleQuietly(m);
                    m.invoke(rawNm, hostPkg, slice);
                    return true;
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "invokeCreateNotificationChannelsDirect failed: " + t.getMessage());
        }
        return false;
    }

    private static List<Method> collectCandidateMethods(Object target, String preferredInterfaceName, String methodName) {
        List<Method> result = new ArrayList<>();
        try {
            Class<?> preferred = Class.forName(preferredInterfaceName);
            if (preferred.isInstance(target)) {
                addMatchingMethods(result, preferred.getMethods(), methodName);
            }
        } catch (Throwable ignored) {
        }
        for (Class<?> cls = target.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            for (Class<?> iface : cls.getInterfaces()) {
                if (Modifier.isPublic(iface.getModifiers())) {
                    addMatchingMethods(result, iface.getMethods(), methodName);
                }
            }
        }
        addMatchingMethods(result, target.getClass().getMethods(), methodName);
        return result;
    }

    private static void addMatchingMethods(List<Method> out, Method[] methods, String methodName) {
        if (methods == null) {
            return;
        }
        for (Method m : methods) {
            if (methodName.equals(m.getName())) {
                out.add(m);
            }
        }
    }

    private static void setAccessibleQuietly(@Nullable Method method) {
        if (method == null) {
            return;
        }
        try {
            method.setAccessible(true);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static Object getDirectSystemNotificationManager() {
        try {
            IBinder binder = BRServiceManager.get().getService(Context.NOTIFICATION_SERVICE);
            if (binder instanceof BinderInvocationStub) {
                try {
                    Object base = Reflector.with(binder).field("mBase").get();
                    if (base != null && !Proxy.isProxyClass(base.getClass())) {
                        return base;
                    }
                } catch (Throwable ignored) {
                }
                try {
                    IBinder rawBinder = Reflector.with(binder).field("mBaseBinder").get();
                    if (rawBinder != null) {
                        Object rawService = asINotificationManager(rawBinder);
                        if (rawService != null && !Proxy.isProxyClass(rawService.getClass())) {
                            return rawService;
                        }
                    }
                } catch (Throwable ignored) {
                }
            } else if (binder != null) {
                Object rawService = asINotificationManager(binder);
                if (rawService != null && !Proxy.isProxyClass(rawService.getClass())) {
                    return rawService;
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            IInterface sService = BRNotificationManager.get().sService();
            if (sService != null) {
                if (Proxy.isProxyClass(sService.getClass())) {
                    InvocationHandler handler = Proxy.getInvocationHandler(sService);
                    if (handler instanceof ClassInvocationStub) {
                        Object base = Reflector.with(handler).field("mBase").get();
                        if (base != null && !Proxy.isProxyClass(base.getClass())) {
                            return base;
                        }
                    }
                } else {
                    return sService;
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            IInterface sm = BRServiceManager.get().getIServiceManager();
            if (sm != null) {
                Method getService = null;
                for (Method m : collectCandidateMethods(sm, "android.os.IServiceManager", "getService")) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == String.class) {
                        getService = m;
                        break;
                    }
                }
                if (getService != null) {
                    setAccessibleQuietly(getService);
                    Object rawBinderObj = getService.invoke(sm, Context.NOTIFICATION_SERVICE);
                    if (rawBinderObj instanceof IBinder) {
                        Object rawService = asINotificationManager((IBinder) rawBinderObj);
                        if (rawService != null && !Proxy.isProxyClass(rawService.getClass())) {
                            return rawService;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Nullable
    private static Object asINotificationManager(IBinder binder) {
        try {
            Class<?> stubClass = Class.forName("android.app.INotificationManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            setAccessibleQuietly(asInterface);
            return asInterface.invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static class P0 extends ProxyService {

    }

    public static class P1 extends ProxyService {

    }

    public static class P2 extends ProxyService {

    }

    public static class P3 extends ProxyService {

    }

    public static class P4 extends ProxyService {

    }

    public static class P5 extends ProxyService {

    }

    public static class P6 extends ProxyService {

    }

    public static class P7 extends ProxyService {

    }

    public static class P8 extends ProxyService {

    }

    public static class P9 extends ProxyService {

    }

    public static class P10 extends ProxyService {

    }

    public static class P11 extends ProxyService {

    }

    public static class P12 extends ProxyService {

    }

    public static class P13 extends ProxyService {

    }

    public static class P14 extends ProxyService {

    }

    public static class P15 extends ProxyService {

    }

    public static class P16 extends ProxyService {

    }

    public static class P17 extends ProxyService {

    }

    public static class P18 extends ProxyService {

    }

    public static class P19 extends ProxyService {

    }

    public static class P20 extends ProxyService {

    }

    public static class P21 extends ProxyService {

    }

    public static class P22 extends ProxyService {

    }

    public static class P23 extends ProxyService {

    }

    public static class P24 extends ProxyService {

    }

    public static class P25 extends ProxyService {

    }

    public static class P26 extends ProxyService {

    }

    public static class P27 extends ProxyService {

    }

    public static class P28 extends ProxyService {

    }

    public static class P29 extends ProxyService {

    }

    public static class P30 extends ProxyService {

    }

    public static class P31 extends ProxyService {

    }

    public static class P32 extends ProxyService {

    }

    public static class P33 extends ProxyService {

    }

    public static class P34 extends ProxyService {

    }

    public static class P35 extends ProxyService {

    }

    public static class P36 extends ProxyService {

    }

    public static class P37 extends ProxyService {

    }

    public static class P38 extends ProxyService {

    }

    public static class P39 extends ProxyService {

    }

    public static class P40 extends ProxyService {

    }

    public static class P41 extends ProxyService {

    }

    public static class P42 extends ProxyService {

    }

    public static class P43 extends ProxyService {

    }

    public static class P44 extends ProxyService {

    }

    public static class P45 extends ProxyService {

    }

    public static class P46 extends ProxyService {

    }

    public static class P47 extends ProxyService {

    }

    public static class P48 extends ProxyService {

    }

    public static class P49 extends ProxyService {

    }
}
