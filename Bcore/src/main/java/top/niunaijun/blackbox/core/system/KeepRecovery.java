package top.niunaijun.blackbox.core.system;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualAudit;
import top.niunaijun.blackbox.DualPause;
import top.niunaijun.blackbox.DualRelay;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.ProxyService;

/** Debug service only. Each connection object is a single attempt and owns its callbacks. */
final class KeepRecovery {
    private final DaemonService host;
    private final ScheduledExecutorService worker;
    // A stalled provider or app startup must not prevent a timeout from being observed.
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Map<Integer, Attempt> attempts = new HashMap<>();
    // A delayed retry owns a particular failure, even when two attempts use the same scope.
    private static final class Failure {
        final String scope;
        Failure(String scope) { this.scope = scope; }
    }
    private final Map<Integer, Failure> failed = new HashMap<>();
    private DualPause paused;
    private ScheduledFuture<?> expiry;
    private boolean closed;

    KeepRecovery(DaemonService host, ScheduledExecutorService worker) {
        this.host = host;
        this.worker = worker;
    }

    private static void event(String stage) {
        Log.i("MuseAudit", "event=keep_" + stage);
    }

    synchronized void shutdown() {
        closed = true;
        endLease();
        for (Attempt attempt : attempts.values()) attempt.detach();
        attempts.clear();
        failed.clear();
        timer.shutdownNow();
    }

    synchronized void warmup(int user) {
        if (closed || attempts.containsKey(user) || failed.containsKey(user)
                || (paused != null && paused.user == user)) return;
        String scope = DualPause.ownerOf(user);
        if (scope != null) request(user, scope, "startup", true);
    }

    // Caller holds this monitor. Reserve before scheduling, so expiry and manual requests coalesce.
    private int request(int user, String scope, String source, boolean retry) {
        if (closed) return DualPause.UNAVAILABLE;
        if (attempts.containsKey(user)) return DualPause.PENDING;
        Attempt next = new Attempt(user, scope, retry);
        attempts.put(user, next);
        failed.remove(user);
        event("request_" + source);
        try {
            next.timeout = timer.schedule(next::onTimeout, 30, TimeUnit.SECONDS);
            worker.execute(next::begin);
            return DualPause.PENDING;
        } catch (RuntimeException refused) {
            next.fail("queue_failed");
            return DualPause.FAILED;
        }
    }

    private final class Attempt implements ServiceConnection {
        final int user;
        final String scope;
        final boolean retry;
        ScheduledFuture<?> timeout;
        ProcessRecord record;
        IBinder connected;
        boolean registered;
        final IBinder.DeathRecipient death = () -> fail("binder_died");

        Attempt(int user, String scope, boolean retry) {
            this.user = user;
            this.scope = scope;
            this.retry = retry;
        }

        private boolean current() {
            return !closed && attempts.get(user) == this;
        }

        private boolean valid() {
            synchronized (KeepRecovery.this) {
                if (!current() || record == null) return false;
            }
            return scope.equals(record.museOwner) && MuseProcesses.installed(user, scope)
                    && BProcessManagerService.get().ownsMuse(record, user);
        }

        void begin() {
            try {
                synchronized (KeepRecovery.this) {
                    if (!current()) return;
                }
                event("lookup");
                MuseProcesses.Target target = BProcessManagerService.get().prepareMuse(user, scope);
                if (target == null) {
                    fail("lookup_rejected");
                    return;
                }
                synchronized (KeepRecovery.this) {
                    if (!current()) return;
                    record = target.record;
                }
                if (!valid()) {
                    fail("owner_rejected");
                    return;
                }
                if (target.fresh) {
                    // ProxyService rejects uninitialized guests. Only a newly allocated process
                    // takes this path. Never invoke bindApplication on a cached or reused record.
                    event("cold_init");
                    record.bActivityThread.bindApplication();
                    event("cold_init_return");
                    if (!valid()) {
                        fail("cold_invalid");
                        return;
                    }
                } else {
                    event("existing");
                }
                Intent intent = new Intent(ProxyService.ACTION_KEEP_ALIVE);
                intent.setComponent(new ComponentName(BlackBoxCore.getHostPkg(),
                        ProxyManifest.getProxyService(record.bpid)));
                intent.putExtra("keep_user", user);
                intent.putExtra("keep_slot", record.bpid);
                // Force Android to deliver the new binding's own extras, even after a fast retry.
                if (Build.VERSION.SDK_INT >= 29) intent.setIdentifier(UUID.randomUUID().toString());
                synchronized (KeepRecovery.this) {
                    if (!current()) return;
                    if (!scope.equals(DualPause.ownerOf(user)) || !threadLive()) {
                        fail("stale");
                        return;
                    }
                    event("bind_begin");
                    registered = true;
                    if (!host.bindService(intent, this, Context.BIND_AUTO_CREATE)) {
                        fail("bind_declined");
                    } else {
                        event("bind_accepted");
                    }
                }
            } catch (Exception error) {
                fail(registered ? "bind_exception" : "prepare_exception");
            }
        }

        private boolean threadLive() {
            return record != null && record.bActivityThread != null
                    && record.bActivityThread.asBinder().isBinderAlive();
        }

        int status(String owner) {
            // A startup connection may predate creation of the first dual-task marker.
            if (!scope.isEmpty() && !scope.equals(owner)) return DualPause.UNSAFE;
            if (connected == null) return DualPause.PENDING;
            return connected.isBinderAlive() && threadLive() ? DualPause.BOUND : DualPause.FAILED;
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            synchronized (KeepRecovery.this) {
                if (!current() || !registered || connected != null) return;
                event("callback");
                try {
                    worker.execute(() -> accept(name, binder));
                } catch (RuntimeException error) {
                    fail("callback_exception");
                }
            }
        }

        private void accept(ComponentName name, IBinder binder) {
            try {
                if (!valid() || name == null || !BlackBoxCore.getHostPkg().equals(name.getPackageName())
                        || !ProxyManifest.getProxyService(record.bpid).equals(name.getClassName())
                        || binder == null || !binder.isBinderAlive()) {
                    fail("callback_rejected");
                    return;
                }
                synchronized (KeepRecovery.this) {
                    if (!current() || connected != null) return;
                    if (!threadLive() || !scope.equals(DualPause.ownerOf(user))) {
                        fail("callback_stale");
                        return;
                    }
                    binder.linkToDeath(death, 0);
                    connected = binder;
                    timeout.cancel(false);
                    event("bound");
                }
            } catch (Exception error) {
                fail("callback_exception");
            }
        }

        void onTimeout() {
            synchronized (KeepRecovery.this) {
                if (connected == null) fail("timeout");
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) { fail("disconnected"); }
        @Override public void onBindingDied(ComponentName name) { fail("binding_died"); }
        @Override public void onNullBinding(ComponentName name) { fail("null_binding"); }

        void detach() {
            if (timeout != null) timeout.cancel(false);
            if (connected != null) {
                try { connected.unlinkToDeath(death, 0); } catch (RuntimeException ignored) {}
                connected = null;
            }
            if (registered) {
                registered = false;
                try { host.unbindService(this); } catch (RuntimeException ignored) { event("unbind_exception"); }
            }
        }

        void fail(String reason) {
            synchronized (KeepRecovery.this) {
                if (!current()) return;
                boolean recoverOnce = retry && connected != null;
                attempts.remove(user);
                Failure failure = new Failure(scope);
                failed.put(user, failure);
                event(reason);
                detach();
                if (recoverOnce) {
                    // Only a previously confirmed connection gets one automatic recovery.
                    // A manual retry, newer attempt or another generation invalidates this callback.
                    timer.schedule(() -> {
                        synchronized (KeepRecovery.this) {
                            if (!closed && failed.get(user) == failure && scope.equals(DualPause.ownerOf(user))
                                    && !attempts.containsKey(user) && (paused == null || paused.user != user))
                                request(user, scope, "disconnect", false);
                        }
                    }, 5, TimeUnit.SECONDS);
                }
            }
        }
    }

    private void endLease() {
        if (expiry != null) expiry.cancel(false);
        expiry = null;
        if (paused != null) paused.close();
        paused = null;
    }

    private int release(DualPause ticket, boolean automatic) {
        if (closed || paused != ticket) return DualPause.UNAVAILABLE;
        if (automatic || ticket.expired()) event("expired");
        endLease();
        if (!ticket.current()) {
            event("generation_changed");
            return DualPause.REJECTED;
        }
        return request(ticket.user, ticket.owner, automatic ? "expiry" : "manual", true);
    }

    int control(int user, String scope, int op, DualRelay relay) {
        if (op < DualPause.STATUS || op > DualPause.CHECK || !DualPause.owns(user, scope))
            return DualPause.REJECTED;
        if (!MuseProcesses.installed(user, scope)) return DualPause.UNSAFE;
        DualPause proof;
        synchronized (this) {
            if (closed) return DualPause.UNAVAILABLE;
            if (paused != null) {
                if (!paused.matches(user, scope)) return DualPause.OTHER;
                if (op == DualPause.STATUS) {
                    if (paused.expired()) return DualPause.EXPIRED;
                    return paused.exited() ? DualPause.EXITED : DualPause.PAUSED;
                }
                if (op == DualPause.RESUME) return release(paused, false);
                if (op != DualPause.CHECK || paused.expired() || !paused.exited()) return DualPause.UNSAFE;
                proof = paused;
            } else {
                if (op == DualPause.CHECK) return DualPause.UNSAFE;
                Attempt active = attempts.get(user);
                Failure failure = failed.get(user);
                if (failure != null && !failure.scope.isEmpty() && !failure.scope.equals(scope))
                    return DualPause.UNSAFE;
                int state = active == null ? (failure != null ? DualPause.FAILED : DualPause.NOT_BOUND)
                        : active.status(scope);
                if (op == DualPause.STATUS) return state;
                if (op == DualPause.RESUME) {
                    if (state != DualPause.NOT_BOUND && state != DualPause.FAILED) return state;
                    if (active != null) {
                        attempts.remove(user);
                        active.detach();
                    }
                    return request(user, scope, state == DualPause.FAILED ? "manual_retry" : "manual_missing", true);
                }
                if (state != DualPause.BOUND) return state;
                return pause(user, scope, relay, active);
            }
        }
        if (!BProcessManagerService.get().canRecoverMuse(user, proof.bpid)
                || !proof.unchanged(DualAudit.load(BlackBoxCore.getContext()))) return DualPause.UNSAFE;
        synchronized (this) {
            return !closed && paused == proof && proof.current() && !proof.expired()
                    && !attempts.containsKey(user) ? DualPause.EXITED : DualPause.UNSAFE;
        }
    }

    private int pause(int user, String scope, DualRelay relay, Attempt conn) {
        ProcessRecord record = conn.record;
        if (!MuseProcesses.isMain(record, user) || !conn.threadLive() || record.museOwner == null
                || (!record.museOwner.isEmpty() && !scope.equals(record.museOwner))) return DualPause.UNSAFE;
        DualAudit.Entry[] baseline = DualAudit.load(BlackBoxCore.getContext());
        IBinder process = relay.pauseProof(user, scope, record.bpid, baseline);
        if (process == null || !DualPause.owns(user, scope)) return DualPause.UNSAFE;
        DualPause ticket = new DualPause(user, scope, record.bpid, process,
                record.bActivityThread.asBinder(), baseline);
        try {
            ticket.watch();
            expiry = timer.schedule(() -> {
                synchronized (KeepRecovery.this) {
                    if (!closed && paused == ticket) release(ticket, true);
                }
            }, DualPause.WINDOW_MS, TimeUnit.MILLISECONDS);
            // The first dual icon may have created the marker after an ordinary daemon startup.
            // Both exact live documents and the marker have now been proved by pauseProof.
            record.museOwner = scope;
            host.unbindService(conn);
            conn.registered = false;
            attempts.remove(user);
            conn.detach();
            paused = ticket;
            event("paused");
            return DualPause.PAUSED;
        } catch (Exception failure) {
            if (expiry != null) expiry.cancel(false);
            ticket.close();
            event("pause_exception");
            return DualPause.UNAVAILABLE;
        }
    }
}
