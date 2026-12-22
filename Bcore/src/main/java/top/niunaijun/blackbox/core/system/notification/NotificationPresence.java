package top.niunaijun.blackbox.core.system.notification;

import android.annotation.TargetApi;
import android.app.NotificationManager;
import android.service.notification.StatusBarNotification;
import android.util.Pair;
import java.util.LinkedHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import static top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;

/** Best-effort evidence only. Never repost, modify, or read notification content. */
@TargetApi(23)
final class NotificationPresence {
    private final ScheduledExecutorService worker;
    private final LinkedHashMap<Pair<String,Integer>,Probe> pending = new LinkedHashMap<>();
    private boolean scheduled;

    NotificationPresence() { this(Executors.newSingleThreadScheduledExecutor()); }
    NotificationPresence(ScheduledExecutorService worker) { this.worker = worker; }

    private static final class Probe {
        final NotificationRecord state;
        final NotificationChecks.Submission request;
        final int user;
        Probe(NotificationRecord state, NotificationChecks.Submission request, int user) {
            this.state = state;
            this.request = request;
            this.user = user;
        }
    }

    // Called under the same server monitor as enqueue/cancel/clear. Limit queued work
    // to a single initial batch and one follow-up per batch. Never capture a Notification.
    void schedule(Object lock, NotificationManager manager, NotificationRecord state,
                  Pair<String,Integer> key, NotificationChecks.Submission request, int user) {
        try {
            pending.remove(key);
            pending.put(key,new Probe(state,request,user));
            if (pending.size() > 64) pending.remove(pending.keySet().iterator().next());
            if (scheduled) return;
            scheduled = true;
            worker.schedule(() -> check(lock,manager),1500,TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {
            pending.clear();
            scheduled = false;
            request.snapshot(user,Event.snapshot_unavailable);
        }
    }

    private void check(Object lock, NotificationManager manager) {
        LinkedHashMap<Pair<String,Integer>,Probe> batch;
        synchronized (lock) {
            scheduled = false;
            batch = new LinkedHashMap<>(pending);
            pending.clear();
        }
        sample(lock,manager,batch,false);
    }

    // Android can return from notify before the row appears. Recheck only
    // missing rows once. Never hold the server monitor across the system call.
    private void sample(Object lock, NotificationManager manager,
                        LinkedHashMap<Pair<String,Integer>,Probe> batch, boolean finalCheck) {
        LinkedHashMap<Pair<String,Integer>,Probe> missing = new LinkedHashMap<>();
        StatusBarNotification[] rows = null;
        try { rows = manager.getActiveNotifications(); }
        catch (RuntimeException | LinkageError ignored) { }
        for (java.util.Map.Entry<Pair<String,Integer>,Probe> entry : batch.entrySet()) {
            Pair<String,Integer> key = entry.getKey();
            Probe probe = entry.getValue();
            Event result = presence(rows,key.first,key.second);
            synchronized (lock) {
                if (probe.state.timing.get(key) != probe.request) continue;
                if (result == Event.not_active && !finalCheck) missing.put(key,probe);
                else probe.request.snapshot(probe.user,
                        finalCheck && result == Event.active ? Event.active_late : result);
            }
        }
        if (missing.isEmpty()) return;
        try {
            worker.schedule(() -> sample(lock,manager,missing,true),3500,TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {
            synchronized (lock) {
                missing.forEach((key,probe) -> {
                    if (probe.state.timing.get(key) == probe.request)
                        probe.request.snapshot(probe.user,Event.snapshot_unavailable);
                });
            }
        }
    }

    static Event presence(StatusBarNotification[] rows, String tag, int id) {
        if (rows == null) return Event.snapshot_unavailable;
        for (StatusBarNotification row : rows) {
            if (row != null && id == row.getId() && tag.equals(row.getTag())) return Event.active;
        }
        return Event.not_active;
    }
}
