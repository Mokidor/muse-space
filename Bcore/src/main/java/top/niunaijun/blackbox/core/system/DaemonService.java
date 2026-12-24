package top.niunaijun.blackbox.core.system;

import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.DualPause;
import top.niunaijun.blackbox.DualRelay;
import android.app.Notification;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class DaemonService extends Service {
    public static final String TAG = "DaemonService";
    private static final String MUSE_PKG = "com.facebook.aura";
    private static final int NOTIFY_ID = BlackBoxCore.getHostPkg().hashCode();
    private static final String CHANNEL_ID = "musespace_daemon_channel";
    private static final String CHANNEL_NAME = "Muse Space Background";
    private static final String CHANNEL_DESCRIPTION = "Keeps Muse Space running in background";

    private final ScheduledExecutorService mWarmupExecutor = Executors.newSingleThreadScheduledExecutor();
    // The diagnostic path has a separate per-user controller and never falls through to legacy IPC.
    private static volatile DaemonService active;
    private volatile KeepRecovery recovery;
    private volatile NotificationKeeper keeper;
    private volatile boolean mDestroyed = false;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (SpaceTrace.enabled()) {
            recovery = new KeepRecovery(this, mWarmupExecutor);
        } else {
            keeper = new NotificationKeeper(this, mWarmupExecutor);
        }
        active = this;
        Log.d(TAG, "DaemonService onCreate");
        if (BuildCompat.isOreo()) {
            createNotificationChannel();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "DaemonService onStartCommand");
        try {
            if (BuildCompat.isOreo()) {
                if (!startForegroundService()) {
                    NotificationChecks.record(Event.foreground_failed);
                    stopSelf();
                    return START_NOT_STICKY;
                }
            }
            if (keeper != null) {
                NotificationChecks.record(Event.daemon_started);
                keeper.start();
            } else scheduleWarmupAllSpaces(1000L);
            Log.d(TAG, "DaemonService started successfully");
            return START_STICKY;
        } catch (Exception e) {
            Log.e(TAG, "Error starting DaemonService: " + e.getMessage(), e);
            return START_STICKY;
        }
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "DaemonService onDestroy");
        mDestroyed = true;
        if (active == this) active = null;
        if (recovery != null) recovery.shutdown();
        if (keeper != null) {
            keeper.close();
            NotificationChecks.record(Event.daemon_stopped);
        }
        mWarmupExecutor.shutdownNow();
        super.onDestroy();
    }

    private void scheduleWarmupAllSpaces(long delayMs) {
        if (mDestroyed) {
            return;
        }
        try {
            mWarmupExecutor.schedule(this::warmupAllMuseSpaces, delayMs, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule Muse warmup: " + t.getMessage());
        }
    }

    private void warmupAllMuseSpaces() {
        if (mDestroyed) {
            return;
        }
        try {
            List<BUserInfo> users = BUserManagerService.get().getUsers();
            if (users == null || users.isEmpty()) {
                return;
            }
            for (BUserInfo user : users) {
                if (mDestroyed) {
                    return;
                }
                if (!BPackageManagerService.get().isInstalled(MUSE_PKG, user.id)) {
                    continue;
                }
                warmupAndBindSpace(user.id);
                try {
                    Thread.sleep(600L);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error warming up Muse spaces: " + t.getMessage(), t);
        }
    }

    private void warmupAndBindSpace(final int userId) {
        if (recovery != null) {
            recovery.warmup(userId);
            return;
        }
    }

    static boolean holds(ProcessRecord owner) {
        DaemonService service = active;
        return service != null && !service.mDestroyed && service.keeper != null && service.keeper.holds(owner);
    }

    public static void onGuestResume(ProcessRecord caller) {
        DaemonService service = active;
        if (service != null && service.keeper != null && !service.mDestroyed)
            service.keeper.resumed(caller);
    }

    public static void stopNotificationsFor(String pkg, int user) {
        DaemonService service = active;
        if (service != null && service.keeper != null && MUSE_PKG.equals(pkg))
            service.keeper.stop(user);
    }

    public static int control(int user, String scope, int op, DualRelay relay) {
        DaemonService service = active;
        if (!SpaceTrace.enabled() || service == null || service.mDestroyed || service.recovery == null)
            return DualPause.UNAVAILABLE;
        return service.recovery.control(user, scope, op, relay);
    }

    private void createNotificationChannel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_MIN
                );
                channel.setDescription(CHANNEL_DESCRIPTION);
                channel.setShowBadge(false);
                channel.setSound(null, null);
                channel.enableVibration(false);

                NotificationManager notificationManager = getSystemService(NotificationManager.class);
                if (notificationManager != null) {
                    try {
                        notificationManager.deleteNotificationChannel("blackbox_daemon_channel");
                    } catch (Exception ignored) {
                    }
                    notificationManager.createNotificationChannel(channel);
                    Log.d(TAG, "Notification channel created successfully");
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to create notification channel: " + e.getMessage(), e);
        }
    }

    private boolean startForegroundService() {
        try {
            Notification notification = createNotification();
            if (notification == null) {
                Log.e(TAG, "Failed to create notification");
                return false;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } catch (Throwable t) {
                    startForeground(NOTIFY_ID, notification);
                }
            } else {
                startForeground(NOTIFY_ID, notification);
            }
            Log.d(TAG, "Foreground service started successfully");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to start foreground service: " + e.getMessage(), e);
            return false;
        }
    }

    private Notification createNotification() {
        try {
            int smallIcon = getApplicationInfo().icon;
            if (smallIcon == 0) {
                smallIcon = android.R.drawable.ic_dialog_info;
            }
            return new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("Muse Space")
                    .setContentText("Running in background")
                    .setSmallIcon(smallIcon)
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .build();
        } catch (Exception e) {
            Log.e(TAG, "Failed to create notification: " + e.getMessage(), e);
            return null;
        }
    }
}
