package top.niunaijun.blackbox.core.system.notification;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.WeakHashMap;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;

/** Main-thread only. Three passive samples per background transition. No alarm,
 * network access, wake lock, foreground service or reference to a stopped UI. */
public final class BackgroundProbe {
    private BackgroundProbe() {}
    private static final WeakHashMap<Object,Boolean> visible = new WeakHashMap<>();
    private static Handler main;
    private static int epoch;

    public static void transition(Object activity, boolean started) {
        try {
            if (started) {
                visible.put(activity,Boolean.TRUE);
                epoch++;
                if (main != null) main.removeCallbacksAndMessages(null);
                return;
            }
            if (visible.remove(activity) == null || !visible.isEmpty()) return;
            if (main == null) main = new Handler(Looper.getMainLooper());
            int round = ++epoch;
            sample(round,15000,Client.background_15s,Client.background_delayed);
            sample(round,90000,Client.background_90s,Client.background_90s_late);
            sample(round,300000,Client.background_300s,Client.background_300s_late);
        } catch (RuntimeException | LinkageError ignored) {}
    }

    private static void sample(int round, int delay, Client event, Client delayed) {
        long due = SystemClock.elapsedRealtime() + delay;
        main.postDelayed(() -> {
            if (epoch != round || !visible.isEmpty()) return;
            long late = SystemClock.elapsedRealtime() - due;
            NotificationChecks.client(late > 5000 ? delayed : event);
        },delay);
    }
}
