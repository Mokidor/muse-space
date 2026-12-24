package top.niunaijun.blackbox.core.system;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.GuestWatch;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.ProxyService;

/** Release notification warmup only. Each attempt owns its binding and callbacks. */
final class NotificationKeeper {
    private static final int[] BACKOFF = {5, 20, 60};
    private final android.app.Service context;
    private final ScheduledExecutorService timer;
    private final ExecutorService workers;
    private final Map<Integer,Attempt> running = new HashMap<>();
    private final Set<Integer> stopped = new HashSet<>();
    // Keep the 1.3.12 interval between background initializations. Never sleep
    // on the scheduler or delay a foreground resume behind an idle profile.
    private static final long GAP_MS = 600;
    private final java.util.ArrayDeque<Attempt> waiting = new java.util.ArrayDeque<>();
    private Attempt initializing;
    private ScheduledFuture<?> slow, wake;
    private long nextWarm;
    private ScheduledFuture<?> scan;
    private boolean closed;

    NotificationKeeper(android.app.Service context, ScheduledExecutorService timer) {
        this(context,timer,Executors.newFixedThreadPool(2));
    }

    NotificationKeeper(android.app.Service context, ScheduledExecutorService timer, ExecutorService workers) {
        this.context = context;
        this.timer = timer;
        this.workers = workers;
    }

    synchronized void start() {
        if (closed || scan != null && !scan.isDone()) return;
        scan = timer.schedule(() -> discover(0),1,TimeUnit.SECONDS);
    }

    private void discover(int round) {
        boolean found = false;
        try {
            for (BUserInfo info : BUserManagerService.get().getUsers()) {
                if (info.id < 0 || !installed(info)) continue;
                found = true;
                synchronized (this) {
                    if (closed) return;
                    if (!stopped.contains(info.id) && !running.containsKey(info.id))
                        schedule(info,0,0);
                }
            }
        } catch (RuntimeException unavailable) { found = false; }
        if (!found) synchronized (this) {
            if (closed) return;
            NotificationChecks.record(Event.no_profiles);
            if (round < BACKOFF.length)
                scan = timer.schedule(() -> discover(round+1),BACKOFF[round],TimeUnit.SECONDS);
        }
    }

    private static boolean installed(BUserInfo info) {
        return BUserManagerService.get().getUserInfo(info.id) == info &&
                BPackageManagerService.get().isInstalled(MuseProcesses.PKG,info.id);
    }

    // Hold the monitor only for state transitions, not guest initialization.
    private void schedule(BUserInfo info, int failures, int delay) {
        Attempt a = new Attempt(info,failures);
        running.put(info.id,a);
        if (delay == 0) enqueue(a);
        else a.pending = timer.schedule(() -> enqueue(a),delay,TimeUnit.SECONDS);
    }

    private synchronized void enqueue(Attempt a) {
        if (!a.current()) return;
        waiting.addLast(a);
        drain();
    }

    private synchronized void drain() {
        if (closed || initializing != null || waiting.isEmpty()) return;
        long left = nextWarm - SystemClock.elapsedRealtime();
        if (left > 0) {
            if (wake == null) wake = timer.schedule(() -> {
                synchronized (NotificationKeeper.this) { wake = null; drain(); }
            },left,TimeUnit.MILLISECONDS);
            return;
        }
        Attempt a = waiting.removeFirst();
        initializing = a;
        a.started = true;
        // Slow application creation must not hold every subsequent profile.
        // Only release scheduling of the next profile. Do not retry or kill
        // the original guest, and ignore its eventual completion here.
        slow = timer.schedule(() -> finished(a,true),15,TimeUnit.SECONDS);
        workers.execute(() -> {
            try { a.begin(); }
            finally { finished(a,false); }
        });
    }

    private synchronized void finished(Attempt a, boolean delayed) {
        if (closed || initializing != a) return;
        if (delayed && a.current()) NotificationChecks.record(Event.warm_slow,a.info.id);
        if (slow != null) slow.cancel(false);
        slow = null;
        initializing = null;
        nextWarm = SystemClock.elapsedRealtime()+GAP_MS;
        drain();
    }

    // An already running guest may have appeared after discovery, or after
    // the retry budget expired. Never start a guest from a resume callback.
    synchronized void resumed(ProcessRecord caller) {
        if (closed || caller == null || !MuseProcesses.isMain(caller,caller.userId) ||
                stopped.contains(caller.userId)) return;
        Attempt old = running.get(caller.userId);
        // A real foreground resume during backoff can supply the exact
        // replacement immediately. Never race a bind that has already begun.
        if (old != null && !old.bound && !old.notStarted()) return;
        if (old != null && old.process == caller) {
            old.queueSample();
            NotificationChecks.process(Event.resume_bound,caller.userId,caller.diagnosticNumber);
            return;
        }
        workers.execute(() -> {
            int user = caller.userId;
            BUserInfo info = BUserManagerService.get().getUserInfo(user);
            if (info == null || !installed(info) ||
                    BProcessManagerService.get().findProcessRecord(MuseProcesses.PKG,MuseProcesses.PKG,user) != caller)
                return;
            Attempt next;
            synchronized (NotificationKeeper.this) {
                if (closed || stopped.contains(user) || running.get(user) != old) return;
                if (old != null && !old.bound && !old.notStarted()) return;
                int failures = old != null && old.notStarted() ? old.failures : 0;
                if (old != null) old.detach();
                next = new Attempt(info,failures);
                next.started = true;
                running.put(user,next);
                NotificationChecks.record(Event.resume_bind,user);
            }
            next.begin(caller);
        });
    }

    synchronized boolean holds(ProcessRecord owner) {
        if (owner == null || closed || stopped.contains(owner.userId)) return false;
        Attempt a = running.get(owner.userId);
        return a != null && a.bound && a.process == owner && a.live(owner);
    }

    synchronized void stop(int user) {
        stopped.add(user);
        Attempt a = running.remove(user);
        if (a != null) a.detach();
    }

    synchronized void close() {
        closed = true;
        if (scan != null) scan.cancel(false);
        if (slow != null) slow.cancel(false);
        if (wake != null) wake.cancel(false);
        waiting.clear();
        initializing = null;
        for (Attempt a : running.values()) a.detach();
        running.clear();
        workers.shutdownNow();
    }

    private final class Attempt implements ServiceConnection {
        final BUserInfo info;
        final int failures;
        ScheduledFuture<?> pending;
        boolean registered, bound, started;
        boolean notStarted() { return !started; }
        long since;
        ComponentName expected;
        ProcessRecord process;
        GuestWatch death;

        Attempt(BUserInfo info, int failures) { this.info=info; this.failures=failures; }
        boolean current() { return !closed && running.get(info.id)==this; }

        void begin() { begin(null); }

        void begin(ProcessRecord resumed) {
            Event failure = Event.process_unavailable;
            try {
                synchronized (NotificationKeeper.this) { if (!current()) return; }
                if (!installed(info)) {
                    synchronized (NotificationKeeper.this) {
                        if (current()) running.remove(info.id);
                    }
                    return;
                }
                String pkg = MuseProcesses.PKG;
                ProcessRecord p = resumed != null ? resumed : BProcessManagerService.get().startProcessLocked(pkg,pkg,info.id,-1,-1);
                if (p==null || !MuseProcesses.isMain(p,info.id) || !live(p)) { fail(failure); return; }
                synchronized (NotificationKeeper.this) { if (!current()) return; }
                failure = Event.init_failed;
                if (resumed == null) {
                    NotificationChecks.process(Event.warm_serial,info.id,p.diagnosticNumber);
                    p.bActivityThread.bindApplication();
                }
                if (!installed(info) || !live(p) ||
                        BProcessManagerService.get().findProcessRecord(pkg,pkg,info.id)!=p) {
                    fail(Event.bind_invalid);
                    return;
                }
                failure = Event.bind_declined;
                Intent intent = new Intent(ProxyService.ACTION_KEEP_ALIVE);
                ComponentName component = new ComponentName(BlackBoxCore.getHostPkg(),
                        ProxyManifest.getProxyService(p.bpid));
                intent.setComponent(component);
                intent.putExtra("keep_user", info.id);
                intent.putExtra("keep_slot", p.bpid);
                if (Build.VERSION.SDK_INT >= 29) intent.setIdentifier(UUID.randomUUID().toString());
                synchronized (NotificationKeeper.this) {
                    if (!current()) return;
                    expected = component;
                    process = p;
                    registered = true;
                    pending = timer.schedule(() -> {
                        synchronized (NotificationKeeper.this) { if (!bound) fail(Event.bind_timeout); }
                    },30,TimeUnit.SECONDS);
                    if (!context.bindService(intent,this,Context.BIND_AUTO_CREATE)) fail(failure);
                }
            } catch (Exception | LinkageError unavailable) { fail(failure); }
        }

        boolean live(ProcessRecord p) {
            return p.bActivityThread != null && p.bActivityThread.asBinder().isBinderAlive();
        }

        @Override public void onServiceConnected(ComponentName name,IBinder binder) {
            synchronized (NotificationKeeper.this) {
                if (!current() || !registered || bound) return;
                if (name == null || !expected.getPackageName().equals(name.getPackageName()) ||
                        !expected.getClassName().equals(name.getClassName()) ||
                        binder == null || !binder.isBinderAlive() || !live(process)) {
                    fail(Event.bind_invalid);
                    return;
                }
                // Android may leave a ServiceConnection registered after the
                // guest vanishes. Race both signals through the same attempt.
                final IBinder endpoint = process.bActivityThread.asBinder();
                death = GuestWatch.start(endpoint, workers, () -> {
                    synchronized (NotificationKeeper.this) {
                        if (current() && !endpoint.isBinderAlive()) fail(Event.binding_lost);
                    }
                });
                if (!current()) return;
                bound = true;
                since = SystemClock.elapsedRealtime();
                pending.cancel(false);
                NotificationChecks.process(Event.bound,info.id,process.diagnosticNumber);
                queueSample();
                try { workers.execute(() -> PushReceiver.inspect(process)); }
                catch (java.util.concurrent.RejectedExecutionException ignored) {}
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) { fail(Event.disconnected); }
        @Override public void onBindingDied(ComponentName name) { fail(Event.disconnected); }
        @Override public void onNullBinding(ComponentName name) { fail(Event.bind_invalid); }

        // At most one delayed sample per live binding. Does not extend the
        // retry budget, hold a wake lock or reset the clock on fast switching.
        private ScheduledFuture<?> sample;
        void queueSample() {
            if (sample != null && !sample.isDone()) return;
            try {
                sample = timer.schedule(() -> {
                    synchronized (NotificationKeeper.this) {
                        if (!current() || !bound) return;
                        try { workers.execute(() -> PushReceiver.sample(process)); }
                        catch (java.util.concurrent.RejectedExecutionException ignored) {}
                    }
                },90,TimeUnit.SECONDS);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {}
        }

        void detach() {
            waiting.remove(this);
            if (sample != null) sample.cancel(false);
            if (death != null) { death.close(); death = null; }
            if (pending!=null) pending.cancel(false);
            if (registered) {
                registered=false;
                try { context.unbindService(this); } catch (RuntimeException ignored) {}
            }
        }

        void fail(Event event) {
            synchronized (NotificationKeeper.this) {
                if (!current()) return;
                running.remove(info.id);
                NotificationChecks.record(event,info.id);
                detach();
                int count=bound && SystemClock.elapsedRealtime()-since>=60000 ? 0 : failures;
                if (count >= BACKOFF.length) {
                    NotificationChecks.record(Event.retries_exhausted,info.id);
                    return;
                }
                NotificationChecks.record(Event.retry_pending,info.id);
                schedule(info,count+1,BACKOFF[count]);
            }
        }
    }
}
