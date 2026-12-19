package top.niunaijun.blackbox.proxy;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;

import java.lang.ref.WeakReference;
import java.util.Objects;

import black.android.app.BRNotificationO;
import black.android.app.NotificationOContext;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.dispatcher.AppServiceDispatcher;
import top.niunaijun.blackbox.core.system.notification.BNotificationManagerService;
import top.niunaijun.blackbox.fake.frameworks.BNotificationManager;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.NotificationIconHelper;
import top.niunaijun.blackbox.utils.Slog;


public class ProxyService extends Service {
    public static final String TAG = "StubService";
    public static final String ACTION_KEEP_ALIVE = "com.local.musespace.KEEP_ALIVE";
    public static final String EXTRA_REQUIRE_FOREGROUND = "_B_|_require_foreground_";

    private static final String FGS_CHANNEL_ID = "musespace_proxy_fgs_channel";
    private static final String FGS_CHANNEL_NAME = "App Foreground Service";

    private static volatile WeakReference<ProxyService> sActiveInstance;

    private final Binder mKeepAliveBinder = new Binder();
    private volatile int mActiveFgsId = 0;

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
        if (intent != null && intent.getBooleanExtra(EXTRA_REQUIRE_FOREGROUND, false) && mActiveFgsId == 0) {
            promoteInternal(0, null, 0);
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
        mActiveFgsId = 0;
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

    public static boolean promoteToForeground(int id, @Nullable Notification notification, int requestedFgsType) {
        WeakReference<ProxyService> ref = sActiveInstance;
        ProxyService service = ref != null ? ref.get() : null;
        if (service == null) {
            return false;
        }
        return service.promoteInternal(id, notification, requestedFgsType);
    }

    public static boolean demoteFromForeground(boolean removeNotification) {
        WeakReference<ProxyService> ref = sActiveInstance;
        ProxyService service = ref != null ? ref.get() : null;
        if (service == null) {
            return false;
        }
        service.demoteInternal(removeNotification);
        return true;
    }

    private int computeScopedFgsId(int requestedId) {
        int userId = BActivityThread.getUserId();
        String appPkg = BActivityThread.getAppPackageName();
        int hash = Objects.hash(getClass().getName(), userId, appPkg != null ? appPkg : "", requestedId);
        int fgsId = 0x46470000 ^ (Math.abs(hash) & 0x0000FFFF);
        int daemonId = BlackBoxCore.getHostPkg().hashCode();
        if (fgsId == 0 || fgsId == daemonId) {
            fgsId ^= 0x00005A5A;
            if (fgsId == 0) {
                fgsId = 0x46470001;
            }
        }
        return fgsId;
    }

    private boolean promoteInternal(int id, @Nullable Notification notification, int requestedFgsType) {
        int fgsId = computeScopedFgsId(id);
        Notification safeNotif = prepareForegroundNotification(notification);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                int safeType = resolveSafeForegroundServiceTypeApi34(requestedFgsType);
                try {
                    startForeground(fgsId, safeNotif, safeType);
                } catch (SecurityException se) {
                    Slog.w(TAG, "startForeground(type=" + safeType + ") rejected: " + se.getMessage()
                            + ", falling back to SPECIAL_USE");
                    if (safeType != ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) {
                        startForeground(fgsId, safeNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                    } else {
                        throw se;
                    }
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                int safeType = resolveSafeForegroundServiceTypeApi30(requestedFgsType);
                if (safeType != 0) {
                    try {
                        startForeground(fgsId, safeNotif, safeType);
                    } catch (SecurityException se) {
                        Slog.w(TAG, "startForeground(type=" + safeType + ") rejected on API 30-33: " + se.getMessage());
                        startForeground(fgsId, safeNotif);
                    }
                } else {
                    startForeground(fgsId, safeNotif);
                }
            } else {
                startForeground(fgsId, safeNotif);
            }
            mActiveFgsId = fgsId;
            return true;
        } catch (Throwable t) {
            Slog.w(TAG, "promoteInternal failed for fgsId=" + fgsId + ": " + t.getMessage());
            return false;
        }
    }

    private void demoteInternal(boolean removeNotification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(removeNotification ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
            } else {
                stopForeground(removeNotification);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "demoteInternal failed: " + t.getMessage());
        } finally {
            mActiveFgsId = 0;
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
        Notification safeNotif;
        try {
            safeNotif = orig.clone();
        } catch (Throwable ignored) {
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

    @RequiresApi(api = Build.VERSION_CODES.O)
    private String ensureHostChannel(@Nullable String origChannelId) {
        String hostPkg = BlackBoxCore.getHostPkg();
        String appPkg = BActivityThread.getAppPackageName();
        if (origChannelId != null && !origChannelId.isEmpty()) {
            if (origChannelId.contains(BNotificationManagerService.CHANNEL_BLACK)) {
                return origChannelId;
            }
            if (appPkg != null && !appPkg.isEmpty()) {
                try {
                    String mappedId = origChannelId + BNotificationManagerService.CHANNEL_BLACK
                            + appPkg + "-" + BActivityThread.getUserId();
                    if (BNotificationManager.get().getNotificationChannel(origChannelId) == null) {
                        NotificationChannel ch = new NotificationChannel(
                                origChannelId,
                                FGS_CHANNEL_NAME,
                                NotificationManager.IMPORTANCE_HIGH
                        );
                        BNotificationManager.get().createNotificationChannel(ch);
                    }
                    return mappedId;
                } catch (Throwable ignored) {
                }
            }
        }
        if (appPkg != null && !appPkg.isEmpty()) {
            try {
                String mappedId = FGS_CHANNEL_ID + BNotificationManagerService.CHANNEL_BLACK
                        + appPkg + "-" + BActivityThread.getUserId();
                if (BNotificationManager.get().getNotificationChannel(FGS_CHANNEL_ID) == null) {
                    NotificationChannel ch = new NotificationChannel(
                            FGS_CHANNEL_ID,
                            FGS_CHANNEL_NAME,
                            NotificationManager.IMPORTANCE_LOW
                    );
                    ch.setShowBadge(false);
                    BNotificationManager.get().createNotificationChannel(ch);
                }
                return mappedId;
            } catch (Throwable ignored) {
            }
        }
        return hostPkg;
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
