package top.niunaijun.blackbox.core.system;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.ProxyService;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class DaemonService extends Service {
    public static final String TAG = "DaemonService";
    private static final String MUSE_PKG = "com.facebook.aura";
    private static final int NOTIFY_ID = BlackBoxCore.getHostPkg().hashCode();
    private static final String CHANNEL_ID = "musespace_daemon_channel";
    private static final String CHANNEL_NAME = "Muse Space Background";
    private static final String CHANNEL_DESCRIPTION = "Keeps Muse Space running in background";

    private final ScheduledExecutorService mWarmupExecutor = Executors.newSingleThreadScheduledExecutor();
    private final Map<Integer, ServiceConnection> mKeepAliveConnections = new ConcurrentHashMap<>();
    private volatile boolean mDestroyed = false;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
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
                    Log.w(TAG, "Failed to start foreground service, continuing as regular service");
                }
            }
            scheduleWarmupAllSpaces(1000L);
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
        for (Map.Entry<Integer, ServiceConnection> entry : mKeepAliveConnections.entrySet()) {
            try {
                unbindService(entry.getValue());
            } catch (Throwable ignored) {
            }
        }
        mKeepAliveConnections.clear();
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
        if (mDestroyed || mKeepAliveConnections.containsKey(userId)) {
            return;
        }
        try {
            if (!BPackageManagerService.get().isInstalled(MUSE_PKG, userId)) {
                return;
            }
            ProcessRecord record = BProcessManagerService.get()
                    .startProcessLocked(MUSE_PKG, MUSE_PKG, userId, -1, -1);
            if (record == null || record.bActivityThread == null) {
                Log.w(TAG, "Failed to start Muse process for Space " + userId);
                return;
            }
            // Ensure the virtual Application is fully bound (onCreate + HatchGatewayConnectStartupJob)
            // BEFORE binding ProxyService keep-alive; otherwise Android leaves an empty shell process
            // that black-screens when the user later taps that Space's shortcut.
            try {
                record.bActivityThread.bindApplication();
            } catch (Throwable bindErr) {
                Log.w(TAG, "bindApplication failed for Muse Space " + userId + ": " + bindErr.getMessage());
                return;
            }
            Intent bindIntent = new Intent(ProxyService.ACTION_KEEP_ALIVE);
            bindIntent.setComponent(new ComponentName(
                    BlackBoxCore.getHostPkg(),
                    ProxyManifest.getProxyService(record.bpid)
            ));
            ServiceConnection conn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    Log.i(TAG, "Keep-alive bound for Muse Space " + userId + " via " + name.getShortClassName());
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    Log.w(TAG, "Keep-alive disconnected for Muse Space " + userId + "; scheduling recovery");
                    cleanupAndScheduleRecovery(userId);
                }

                @Override
                public void onNullBinding(ComponentName name) {
                    Log.w(TAG, "Keep-alive received null binding for Muse Space " + userId + "; scheduling recovery");
                    cleanupAndScheduleRecovery(userId);
                }
            };
            boolean bound = bindService(bindIntent, conn, Context.BIND_AUTO_CREATE);
            if (bound) {
                mKeepAliveConnections.put(userId, conn);
                Log.i(TAG, "Warmed up and bound Muse Space " + userId + " (bpid=" + record.bpid + ")");
            } else {
                Log.w(TAG, "bindService returned false for Muse Space " + userId);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error warming up/binding Muse Space " + userId + ": " + t.getMessage());
        }
    }

    private void cleanupAndScheduleRecovery(final int userId) {
        ServiceConnection removed = mKeepAliveConnections.remove(userId);
        if (removed != null) {
            try {
                unbindService(removed);
            } catch (Throwable ignored) {
            }
        }
        if (!mDestroyed) {
            try {
                mWarmupExecutor.schedule(() -> warmupAndBindSpace(userId), 5L, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
        }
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
