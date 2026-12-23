package top.niunaijun.blackbox;

import android.app.Activity;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;
import android.os.Binder;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import top.niunaijun.blackbox.app.BActivityThread;

/** Diagnostic only. Main-thread callbacks; tab queries require a separate, single-use request. */
public final class DualWatch {
    public static final int CREATED = 1, RESUMED = 2, STOPPED = 3, LOST = 4;
    private static final HashMap<Integer, DualWatch> active = new HashMap<>();
    private static final IBinder process = new Binder();
    public static final int CHECK = 5, CONFIRMED = 6;
    public static final int READ_TABS = 7, TABS = 8, CANCEL_SERIES = 9, COMMIT_TAB = 10;
    public static final int READ_MARKS = 11, MARKS = 12;
    public static final int COLD_BEGIN = 13, COLD_READY = 14, COLD_COMMIT = 15, COLD_DONE = 16;
    public static final int COLD_RELEASE = 17, COLD_FAIL = 18;
    public static final int COLD_GAP = 19, COLD_CONTINUE = 20, COLD_STARTED = 21;
    // Read-only status for this resume. It is not a grant or a saved proof.
    private int guardStop;
    // Shared elapsed-time bounds for one restart request only. A blank
    // frame, focus callback, ACK or repeated message never renews the clock.
    public static final class Budget {
        public static final long NORMAL = 11500, FIRST = 8500, VERIFY = 9500;
        public static final long HARD = FIRST + VERIFY, POST = 5300;
        public static final long DOCUMENT_STEP = 128L;
        public static final long DOCUMENT_STABLE = DOCUMENT_STEP * 3;
        public static final long DOCUMENT = 18000L + VERIFY;
        public static long firstBy(long start,long limit) {
            return firstBy(start,limit,false);
        }
        public static long firstBy(long start,long limit,boolean document) {
            return Math.min(start+(document ? DOCUMENT-VERIFY : FIRST),limit-VERIFY);
        }
        public static long finishBy(long start,long limit,long candidate) {
            return Math.min(limit,Math.max(start+NORMAL,candidate+VERIFY));
        }
    }
    private TabProbe.ColdRun coldRun;
    private WindowLink link;
    private int linkFailure;

    // Called from the guest, not a self-bind by the manager. Only the original
    // observer can supply the same manager endpoint in the guarded BEGIN.
    private final class WindowLink implements android.content.ServiceConnection, IBinder.DeathRecipient {
        final android.content.Context context = BlackBoxCore.getContext();
        final IBinder observer = host.getBinder();
        final Runnable expire = () -> fail("link_timeout");
        IBinder remote;
        boolean requested, watching, ended;

        void open() {
            linkFailure = 0;
            try {
                observer.linkToDeath(this,0);
                watching = true;
                requested = true;
                if (!probe.postDelayed(expire,30000) || !context.bindService(
                        new android.content.Intent(context,ColdWindowService.class),this,
                        android.content.Context.BIND_AUTO_CREATE)) fail("link_refused");
            } catch (Exception | LinkageError ignored) { fail("link_error"); }
        }
        @Override public void onServiceConnected(android.content.ComponentName name, IBinder endpoint) {
            if (ended) return;
            if (remote != null || endpoint == null || !endpoint.isBinderAlive() ||
                    !observer.isBinderAlive()) { fail("link_invalid"); return; }
            remote = endpoint;
            Log.i("MuseDual","event=link_connected");
            if (link == this && coldRun != null) coldRun.linkReady();
        }
        @Override public void onNullBinding(android.content.ComponentName n) { fail("link_null"); }
        @Override public void onBindingDied(android.content.ComponentName n) { fail("link_died"); }
        @Override public void onServiceDisconnected(android.content.ComponentName n) { fail("link_disconnected"); }
        @Override public void binderDied() {
            Log.i("MuseDual","event=observer_died");
            probe.postDelayed(() -> fail("link_owner_lost"),0);
        }
        void fail(String reason) {
            if (ended) return;
            Log.i("MuseDual","event=" + reason);
            linkFailure = TabProbe.linkDetail(reason);
            if (coldRun != null) coldRun.fail(reason);
            close();
        }
        void close() {
            if (ended) return;
            ended = true;
            probe.removeCallbacks(expire);
            if (link == this) link = null;
            try { if (watching) observer.unlinkToDeath(this,0); } catch (Exception ignored) { }
            try { if (requested) context.unbindService(this); }
            catch (Exception ignored) { Log.i("MuseDual","event=link_unbind_error"); }
            Log.i("MuseDual","event=link_closed");
        }
    }


    // Only fixed phase names and a duration. No window, slot, task or node data.
    static void coldTime(String phase, long ms) {
        if (ms >= 0) android.util.Log.i("MuseDualTime","event=" + phase + " ms=" + ms);
    }
    // Durations since scheduling on this same UI thread. No clock origin,
    // callback names, window data, labels or node contents.
    static void queueTime(String phase, long wait, long over, long cpu, long asleep) {
        android.util.Log.i("MuseDualQueue","event=" + phase + " wait_ms=" + wait +
                " late_ms=" + Math.max(0,over) + " cpu_ms=" + Math.max(0,cpu) +
                " sleep_ms=" + Math.max(0,asleep));
    }
    static void walkTime(String phase,long wall,long cpu) {
        Log.i("MuseDualScan","event=" + phase + " wall_ms=" + Math.max(0,wall) +
                " cpu_ms=" + Math.max(0,cpu));
    }
    private boolean armFirst;
    private IBinder resume;
    private TabProbe.Series series;

    // One fixed, finite observation plan per desktop launch. Once committed,
    // replace the unused tail with exactly two read-only observations.
    public static int[] desktopTimes(int commit) {
        int[] times = {0, 500, 1000, 2000, 3000, 4000, 5000, 5500, 6000, 7000, 8000};
        if (commit < 0) return times;
        int when = times[commit];
        int[] plan = java.util.Arrays.copyOf(times, commit + 3);
        plan[commit + 1] = when + 2000;
        plan[commit + 2] = when + 4000;
        return plan;
    }

    private IBinder pendingDesktop;
    // Only the current observer may request a new guard on the next resume.
    private IBinder repairTicket;
    private long repairUntil;
    private long pendingUntil;
    private InputGuard guard;
    private FirstAttach firstAttach;

    // On a fresh document, instrumentation returns from onResume before
    // onPostResume and before the decor is attached. The app can still
    // install its Window.Callback there. Bind once at first attach, never
    // re-arm after input or after a callback change on an interactive root.
    private final class FirstAttach implements android.view.ViewTreeObserver.OnWindowAttachListener {
        final android.view.Window window;
        final android.view.View decor;
        final int task;
        final IBinder ticket = resume;
        final long generation = epoch;
        final long deadline = android.os.SystemClock.elapsedRealtime() + Budget.FIRST;
        final Runnable timeout = () -> complete(false);

        FirstAttach(Activity a, int id) {
            window = a.getWindow();
            decor = window.getDecorView();
            task = id;
        }
        void start() {
            firstAttach = this;
            try {
                decor.getViewTreeObserver().addOnWindowAttachListener(this);
                if (!probe.postDelayed(timeout,Budget.FIRST)) complete(false);
            } catch (RuntimeException | LinkageError failure) { complete(false); }
        }
        void cancel() {
            if (firstAttach != this) return;
            firstAttach = null;
            probe.removeCallbacks(timeout);
            android.view.ViewTreeObserver tree = decor.getViewTreeObserver();
            if (tree.isAlive()) tree.removeOnWindowAttachListener(this);
        }
        @Override public void onWindowAttached() { complete(true); }
        @Override public void onWindowDetached() { complete(false); }

        private void complete(boolean attached) {
            if (firstAttach != this) return;
            cancel();
            if (active.get(task) != DualWatch.this || !resumed || consumed || guard != null ||
                    epoch != generation || resume != ticket || !host.getBinder().isBinderAlive()) return;
            Activity a = owner == null ? null : owner.get();
            long left = deadline - android.os.SystemClock.elapsedRealtime();
            guardStop = 13;
            try {
                if (attached && left > 0 && a != null && a.getTaskId() == task && a.isTaskRoot() &&
                        !a.isFinishing() && !a.isDestroyed() && !a.isChangingConfigurations() &&
                        !a.isInMultiWindowMode() && !a.isInPictureInPictureMode() &&
                        a.getWindow() == window && window.getDecorView() == decor &&
                        decor.getRootView() == decor && decor.isAttachedToWindow() &&
                        decor.getWindowToken() != null && window.getCallback() != null) {
                    startGuard(a,ticket,left);
                    if (guard != null) {
                        guard.document(a,true);
                        Log.i("MuseDual","event=first_attach_guard");
                    }
                } else if (left > 0) guardStop = 14;
            } catch (RuntimeException | LinkageError failed) {
                guardStop = 14;
                releaseGuard();
            }
            // The manager still receives the real resume. A missing guard
            // can only generate a negative reply, never a selection.
            if (guard == null && link != null) link.close();
            if (!report(task,RESUMED)) releaseGuard();
        }
    }

    private InputGuard landingGuard;
    // A single successful Back carries only local tab fingerprints and
    // window identity through STOPPED. No Activity, View or grant is retained.
    private TabProbe.Landing parked;

    // Attach only on the specifically challenged resume. Never read coordinates,
    // key values or text. Only a gesture started on the opaque cover is
    // consumed: removing it must never click an unseen control underneath.
    private final class InputGuard extends androidx.appcompat.view.WindowCallbackWrapper {
        final android.view.Window original;
        final android.view.View initialDecor;
        final IBinder initialToken;
        final android.view.Window.Callback delegate;
        final IBinder ticket;
        SpaceEntrance entrance;
        TabProbe.Landing parkedResume;
        boolean dismissGesture;
        final SpaceScroll scroll = new SpaceScroll();

        boolean newRoot;
        void document(Activity a, boolean firstResume) {
            if (DualWatch.this.document == null || !DualWatch.this.document.startsWith("ms-space-")) return;
            // Only a newly claimed, guarded document can supply this fact.
            // Never derive it from the selected tab, a retry or a saved task ID.
            newRoot = firstResume;
            parkedResume = parked;
            int task = a.getTaskId(), user = BActivityThread.getUserId();
            entrance = new SpaceEntrance(a,probe,() ->
                    (guard == this || landingGuard == this) && sameWindow(a) && installed() &&
                    resumed && resume == ticket && owner.get() == a && active.get(task) == DualWatch.this &&
                    SpaceTrace.shortcuts() && user == BActivityThread.getUserId() &&
                    "com.facebook.aura".equals(BActivityThread.getAppPackageName()) &&
                    a.getTaskId() == task && !a.isDestroyed() && !a.isFinishing() &&
                    host.getBinder().isBinderAlive(), proof -> {
                        parked = proof;
                        disarm();
                        interrupt();
                    });
            entrance.show();
        }

        void disarm() {
            scroll.reset();
            dismissGesture = false;
            if (entrance != null) entrance.close();
            if (landingGuard == this) {
                landingGuard = null;
                uninstall();
            }
        }
        final Runnable expire = () -> {
            if (guard != this || series != null) return;
            if (coldRun != null) coldRun.fail("guard_timeout");
            else { guardStop = 6; if (link != null) Log.i("MuseDual","event=guard_timeout"); }
            releaseGuard();
        };
        InputGuard(android.view.Window w, IBinder key) {
            super(w.getCallback());
            original = w;
            initialDecor = w.getDecorView();
            initialToken = initialDecor.getWindowToken();
            delegate = w.getCallback();
            ticket = key;
        }
        boolean sameWindow(Activity a) {
            return a.getWindow() == original && original.getDecorView() == initialDecor &&
                    (initialToken == null || initialDecor.getWindowToken() == initialToken);
        }
        // Accept only the exact AndroidX forwarding implementation. A
        // subclass could swallow input. Never trust a name, foreign class
        // loader, arbitrary delegate or a wrapper around the old callback.
        boolean installed() {
            android.view.Window.Callback cb = original.getCallback();
            if (cb == this) return true;
            // Both first and challenged warm resumes can be wrapped by
            // AndroidX after onResume. This does not confer new-root privileges.
            if (entrance == null || document == null || !document.startsWith("ms-space-")) return false;
            for (int depth = 0; depth < 4 && cb != null; depth++) {
                if (cb.getClass() != androidx.appcompat.view.WindowCallbackWrapper.class) return false;
                cb = ((androidx.appcompat.view.WindowCallbackWrapper)cb).getWrapped();
                if (cb == this) return true;
            }
            return false;
        }
        // Some windows reset their callback after post-resume but before
        // first focus. Watch that transition only on a still-covered warm
        // document. Never extend a challenge or restore from an IPC message.
        private android.view.ViewTreeObserver focusTree;
        private final android.view.ViewTreeObserver.OnWindowFocusChangeListener firstFocus = this::firstFocusChanged;
        private void firstFocusChanged(boolean focused) {
            if (focusTree == null) return;
            stopWatchingFocus();
            if (guard != this) return;
            if (!focused) {
                guardStop = 8;
                releaseGuard();
                return;
            }
            Activity a = owner == null ? null : owner.get();
            if (a != null && a.hasWindowFocus() && initialDecor.hasWindowFocus())
                restoreDelegate(a,true);
        }
        void watchFocus(Activity a) {
            if (guard != this || newRoot || consumed || restored || entrance == null ||
                    !entrance.covered() || !installed() || !sameWindow(a) || initialToken == null ||
                    !initialDecor.isAttachedToWindow() || a.hasWindowFocus() || initialDecor.hasWindowFocus()) return;
            try {
                focusTree = initialDecor.getViewTreeObserver();
                focusTree.addOnWindowFocusChangeListener(firstFocus);
            } catch (RuntimeException ignored) { stopWatchingFocus(); }
        }
        void stopWatchingFocus() {
            android.view.ViewTreeObserver tree = focusTree;
            focusTree = null;
            if (tree != null && tree.isAlive()) tree.removeOnWindowFocusChangeListener(firstFocus);
        }
        boolean turnQueued, restored;
        void restoreDelegate(Activity a, boolean late) {
            if (a == null || guard != this || newRoot || entrance == null || restored ||
                    !entrance.covered() || !resumed || consumed || resume != ticket ||
                    owner == null || owner.get() != a || guardStop != 0 || interrupted ||
                    delegate == null || initialToken == null || !sameWindow(a) ||
                    !initialDecor.isAttachedToWindow() || original.getCallback() != delegate ||
                    active.get(a.getTaskId()) != DualWatch.this || a.isFinishing() ||
                    a.isDestroyed() || a.isChangingConfigurations()) return;
            // Only the pre-resume callback by identity, same ticket, original
            // cover and timeout. No new permission to select a tab or park.
            try {
                restored = true;
                original.setCallback(this);
                NotificationChecks.client(late ? Client.resume_delegate_late : Client.resume_delegate_restored);
            } catch (RuntimeException ignored) { releaseGuard(); }
        }
        void uninstall() {
            // Avoid stacking stale guards across repeated warm resumes.
            // Restore only through exact, stateless forwarders ending at
            // this guard. Never touch a replacement or a subclass.
            if (installed()) original.setCallback(delegate);
        }
        boolean current(Activity a) {
            return guard == this && sameWindow(a) && installed();
        }
        void interrupt() {
            if (guard != this) return;
            if (coldRun != null) coldRun.fail("input");
            else { guardStop = 7; if (link != null) Log.i("MuseDual","event=guard_input"); }
            if (series != null) series.interrupted();
            releaseGuard();
        }
        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            if (entrance != null && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                if (dismissGesture) disarm(); // missing UP or CANCEL
                if (entrance.covered()) {
                    dismissGesture = true;
                    entrance.close();
                    interrupt();
                    return true;
                }
            }
            if (dismissGesture) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP ||
                        e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) disarm();
                return true;
            }
            // Only an existing root handler can survive a scroll. Any
            // input still ends selection immediately, even before touch slop.
            if (entrance != null) {
                entrance.reveal();
                if (entrance.armed() && !scroll.keep(owner.get(),e)) {
                    NotificationChecks.client(Client.back_yielded);
                    disarm();
                }
            }
            interrupt();
            return super.dispatchTouchEvent(e);
        }
        @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
            disarm();
            interrupt();
            return super.dispatchKeyEvent(e);
        }
        @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
            disarm();
            interrupt();
            return super.dispatchGenericMotionEvent(e);
        }
        @Override public boolean dispatchTrackballEvent(android.view.MotionEvent e) {
            disarm();
            interrupt();
            return super.dispatchTrackballEvent(e);
        }
        @Override public void onWindowFocusChanged(boolean focus) {
            if (focus && guard == this && claimedAt != 0L) age("window_focus");
            if (!focus) disarm();
            if (!focus && guard == this) {
                if (coldRun != null) coldRun.fail("focus_lost");
                else { guardStop = 8; if (link != null) Log.i("MuseDual","event=guard_focus"); }
                endSeries();
            }
            super.onWindowFocusChanged(focus);
            // A focus callback may itself synchronously restore the delegate.
            if (focus && guard == this && owner != null) restoreDelegate(owner.get(), true);
        }
    }

    private void releaseGuard() {
        if (!armFirst && link != null) link.close();
        InputGuard old = guard;
        guard = null;
        if (old == null) return;
        old.stopWatchingFocus();
        probe.removeCallbacks(old.expire);
        if (old.entrance != null && (old.dismissGesture || old.entrance.armed()) &&
                old.installed()) {
            // Keep only the Back callback and the input veto. The IPC guard,
            // all action privileges and the original timeout have ended.
            landingGuard = old;
        } else {
            old.disarm();
            old.uninstall();
        }
    }

    private void startGuard(Activity a, IBinder key) {
        startGuard(a,key,Budget.FIRST);
    }

    private void startGuard(Activity a, IBinder key, long remaining) {
        try {
            guard = new InputGuard(a.getWindow(), key);
            a.getWindow().setCallback(guard);
            guardStop = 0;
            // Only a newly claimed independent document has a cold manager
            // handshake here. Keep observing input while BEGIN is in transit.
            // No artificial delay, re-arming or change to the scan deadline.
            boolean coldDocument = measureResume && key == resume &&
                    document != null && document.startsWith("ms-space-");
            probe.postDelayed(guard.expire, coldDocument ? remaining : 3000L);
        } catch (Exception | LinkageError ignored) { releaseGuard(); }
    }

    // A changed callback still vetoes all navigation. Only a previously parked
    // root may reclaim Back through Android's independent dispatcher. Never
    // install another Window.Callback over a replacement or revive the grant.
    private ParkedBack backOnly;
    private final class ParkedBack implements Runnable, android.view.ViewTreeObserver.OnWindowFocusChangeListener {
        final Activity activity;
        final InputGuard old;
        final android.view.Window.Callback replacement;
        final int task, user;
        final long generation = epoch;
        final SpaceEntrance door;
        final android.view.ViewTreeObserver tree;
        int attempts;
        ParkedBack(Activity a, InputGuard g, int id, int profile) {
            activity = a;
            old = g;
            replacement = g.original.getCallback();
            task = id;
            user = profile;
            tree = g.initialDecor.getViewTreeObserver();
            door = new SpaceEntrance(a,probe,this::current, proof -> {
                if (backOnly == this) {
                    parked = proof;
                    close();
                }
            });
        }
        boolean current() {
            return backOnly == this && generation == epoch && resumed && !interrupted &&
                    resume == old.ticket && active.get(task) == DualWatch.this &&
                    owner != null && owner.get() == activity && activity.getTaskId() == task &&
                    !activity.isDestroyed() && !activity.isFinishing() && !activity.isChangingConfigurations() &&
                    host.getBinder().isBinderAlive() && SpaceTrace.shortcuts() &&
                    user == BActivityThread.getUserId() && "com.facebook.aura".equals(BActivityThread.getAppPackageName()) &&
                    old.sameWindow(activity) && tree.isAlive() && old.initialDecor.isAttachedToWindow() &&
                    replacement != null && replacement == old.original.getCallback();
        }
        @Override public void onWindowFocusChanged(boolean focused) {
            if (!focused) close();
        }
        @Override public void run() {
            if (backOnly != this) return;
            try {
                if (current()) {
                    if (!activity.hasWindowFocus() || !old.initialDecor.hasWindowFocus()) {
                        if (++attempts < 5 && probe.postDelayed(this,80)) return;
                    } else if (old.parkedResume.matches(activity,old.initialDecor,this::current)) {
                        tree.addOnWindowFocusChangeListener(this);
                        door.selected(old.parkedResume,true);
                        if (door.armed()) {
                            NotificationChecks.client(Client.back_rearmed);
                            return;
                        }
                    }
                }
            } catch (Exception | LinkageError ignored) { }
            NotificationChecks.client(Client.back_unconfirmed);
            close();
        }
        void close() {
            if (backOnly != this) return;
            backOnly = null;
            probe.removeCallbacks(this);
            if (tree.isAlive()) tree.removeOnWindowFocusChangeListener(this);
            door.close();
        }
    }

    private void endSeries() {
        if (backOnly != null) backOnly.close();
        if (firstAttach != null) firstAttach.cancel();
        if (landingGuard != null) landingGuard.disarm();
        if (guard != null) guard.disarm();
        if (coldRun != null) coldRun.fail("lifecycle");
        if (series != null) series.stop(true);
        releaseGuard();
    }
    private boolean stopped, resumed, consumed;
    public static final int INTERRUPTED = 22;
    private boolean interrupted, starting;

    public static void starting(Activity a) {
        if (active.isEmpty()) return;
        DualWatch w = active.get(a.getTaskId());
        if (w != null && w.owner != null && w.owner.get() == a) w.starting = true;
    }
    private long epoch;

    public static void paused(Activity a) {
        if (android.os.Build.VERSION.SDK_INT >= 34) PinCapture.lifecycle(a,STOPPED);
        if (active.isEmpty()) return;
        for (DualWatch watch : active.values()) {
            if (watch.owner != null && watch.owner.get() == a) {
                watch.endSeries();
                watch.resumed = false;
                watch.epoch++;
            }
        }
    }
    // Keep the handler alive while the original Activity is tracked.
    // Messenger delivers through this same Handler. Only the initial guarded
    // read request may pass a traversal barrier. No front-of-queue insertion,
    // no asynchronous CHECK, commit, continuation, release or timeout.
    private final Handler probe = new Handler(Looper.getMainLooper(), this::check) {
        @Override public boolean sendMessageAtTime(Message m, long when) {
            if (m.what == COLD_BEGIN && android.os.Build.VERSION.SDK_INT >= 34)
                m.setAsynchronous(true);
            return super.sendMessageAtTime(m,when);
        }
    };
    private long claimedAt, resumeCpu;
    private boolean measureResume;
    private void resumePoint(String event) {
        if (measureResume) Log.i("MuseDualPage","event=" + event + " ms=" +
                (System.nanoTime()-claimedAt)/1000000L + " resume_cpu_ms=" +
                Math.max(0L,android.os.SystemClock.currentThreadTimeMillis()-resumeCpu));
    }
    // Called only on the main thread, after the container resume callbacks.
    public static void afterResume(Activity a) {
        for (DualWatch w : active.values()) {
            InputGuard g = w.guard;
            if (g != null && !g.newRoot && g.entrance != null && w.owner != null &&
                    w.owner.get() == a && !g.turnQueued) {
                g.turnQueued = true;
                g.restoreDelegate(a, false);
                g.watchFocus(a);
                // Also cover the rest of ActivityThread's resume transaction.
                // One queue-front check only. Never repair on a timer or on
                // receipt of a delayed IPC request.
                if (w.guard == g && !g.restored && g.installed()) {
                    final long generation = w.epoch;
                    w.probe.postAtFrontOfQueue(() -> {
                        if (w.epoch == generation && w.guard == g && w.owner != null)
                            g.restoreDelegate(w.owner.get(), true);
                    });
                }
            }
            if (w.measureResume && w.owner != null && w.owner.get() == a) {
                w.resumePoint("resume_exit");
                // Passive main-queue witness only. No activity reference,
                // no read or action, no change to the challenge schedule.
                final long generation = w.epoch;
                w.probe.postDelayed(() -> {
                    if (w.epoch == generation && w.resumed && w.guard != null)
                        w.age("resume_turn");
                },0);
                return;
            }
        }
    }
    private void age(String event) {
        if (claimedAt != 0L) Log.i("MuseDualPage","event=" + event + " ms=" +
                (System.nanoTime() - claimedAt)/1000000L);
    }
    private final IBinder instance = new Messenger(probe).getBinder();
    private Messenger host;
    private final String document;
    private WeakReference<Activity> owner;
    // The original instance Binder may outlive its manager. Attest only
    // an observed root finish, never a timeout, LOST alone or recreation.
    private int finishedTask = -1;
    private String finishedLife;

    private DualWatch(IBinder observer, String document) {
        host = new Messenger(observer);
        this.document = document;
    }

    public static void attach(int taskId, IBinder record, String document) {
        attach(taskId,record,document,false);
    }

    public static void attach(int taskId, IBinder record, String document, boolean watchFirstResume) {
        try {
            if (taskId < 0 || !SpaceTrace.shortcuts()
                    || !"com.facebook.aura".equals(BActivityThread.getAppPackageName())) return;
            IBinder observer = BlackBoxCore.getBActivityManager().getService().claimDualTask(taskId, record);
            if (observer == null) {
                Log.i("MuseDual", "event=claim_failed");
                return;
            }
            DualWatch fresh = new DualWatch(observer, document);
            fresh.armFirst = watchFirstResume && android.os.Build.VERSION.SDK_INT >= 34;
            DualWatch old = active.put(taskId, fresh);
            if (old != null) { old.armFirst = false; old.endSeries(); old.report(taskId, LOST); }
            if (fresh.armFirst) {
                fresh.claimedAt = System.nanoTime();
                fresh.link = fresh.new WindowLink();
                fresh.link.open();
            }
        } catch (Exception ignored) { Log.i("MuseDual", "event=attach_failed"); }
    }

    public static void event(Activity a, int phase) {
        event(a,phase,false);
    }

    public static void destroyed(Activity a) {
        event(a,LOST,true);
    }

    private static void event(Activity a, int phase, boolean destroying) {
        if (android.os.Build.VERSION.SDK_INT >= 34) PinCapture.lifecycle(a,phase);
        if (active.isEmpty()) return;
        try {
            int id = a.getTaskId();
            // On removal from Recents Android may detach the token before
            // onDestroy. Resolve only the very same stopped root while it is
            // still strongly reachable in the callback, never by package.
            if (destroying && id == -1 && android.os.Build.VERSION.SDK_INT >= 34 &&
                    !a.isChangingConfigurations() && (a.isFinishing() || a.isDestroyed())) {
                for (java.util.Map.Entry<Integer,DualWatch> entry : active.entrySet()) {
                    DualWatch candidate = entry.getValue();
                    if (!candidate.stopped || candidate.resumed || candidate.owner == null ||
                            candidate.owner.get() != a || candidate.document == null ||
                            !candidate.document.startsWith("ms-space-")) continue;
                    if (id != -1) return;
                    id = entry.getKey();
                }
            }
            DualWatch w = active.get(id);
            if (w == null) return;
            // A new intent interrupts navigation but does not itself destroy a
            // stopped document. Retain only its original weak owner and endpoint.
            // Never infer a STOP, transfer to another Activity or reuse a ticket.
            if (phase == LOST && !destroying && w.stopped && w.owner != null &&
                    w.owner.get() == a && w.document != null && w.document.startsWith("ms-space-") &&
                    android.os.Build.VERSION.SDK_INT >= 34 && DualLife.current() != null &&
                    a.isTaskRoot() && !a.isFinishing() && !a.isDestroyed() && !a.isChangingConfigurations()) {
                w.interrupted = true;
                w.epoch++;
                w.endSeries();
                w.pendingDesktop = w.repairTicket = w.resume = null;
                w.parked = null;
                w.report(id, INTERRUPTED);
                return;
            }
            if (phase == STOPPED || phase == RESUMED) w.starting = false;
            // LOST also means new intent, replacement or configuration change.
            // A system removal may destroy the stopped instance without
            // setting isFinishing. Never infer this from LOST or absence.
            // The host must still verify the signed binding and prove both
            // the document key and the original task number have disappeared.
            boolean destroyedRoot = destroying && w.stopped && !w.resumed &&
                    a.isDestroyed() && android.os.Build.VERSION.SDK_INT >= 34;
            boolean ending = (phase == STOPPED || phase == LOST) && w.owner != null &&
                    w.owner.get() == a && (a.isFinishing() || destroyedRoot) && !a.isChangingConfigurations() &&
                    w.document != null && w.document.startsWith("ms-space-");
            if (phase == CREATED && w.owner == null && a.isTaskRoot()
                    && a.getClass().getName().endsWith(".AuraMainActivity")) {
                w.owner = new WeakReference<>(a);
                w.age("created");
            } else if (w.owner == null || w.owner.get() != a || phase == CREATED) {
                phase = LOST;
            }
            if (a.isFinishing() || a.isDestroyed() || a.isChangingConfigurations()) phase = LOST;
            w.endSeries();
            IBinder next = w.pendingDesktop;
            w.pendingDesktop = null;
            if (phase == RESUMED && next != null && android.os.SystemClock.elapsedRealtime() < w.pendingUntil)
                w.startGuard(a, next);
            IBinder repair = w.repairTicket;
            if (phase == RESUMED && repair != null && android.os.SystemClock.elapsedRealtime() < w.repairUntil)
                w.interrupted = false;
            w.repairTicket = null;
            w.resume = phase == RESUMED ? new Binder() : null;
            if (phase == RESUMED && repair != null && next == null && !w.armFirst &&
                    android.os.SystemClock.elapsedRealtime() < w.repairUntil && w.link == null) {
                w.resume = repair;
                w.link = w.new WindowLink();
                w.link.open();
                w.startGuard(a,repair);
                if (w.guard != null) w.guard.document(a,false);
            }
            boolean awaitAttach = false;
            if (w.armFirst && phase != CREATED) {
                w.armFirst = false;
                if (phase == RESUMED && next == null) {
                    w.age("resume");
                    w.resumeCpu = android.os.SystemClock.currentThreadTimeMillis();
                    w.measureResume = true;
                    if (w.document != null && w.document.startsWith("ms-space-")) {
                        android.view.View decor = a.getWindow().getDecorView();
                        awaitAttach = !decor.isAttachedToWindow() && decor.getWindowToken() == null &&
                                !decor.hasWindowFocus() && !a.hasWindowFocus();
                    }
                    if (!awaitAttach) {
                        w.startGuard(a,w.resume);
                        if (w.guard != null) w.guard.document(a,true);
                    }
                }
                else if (w.link != null) w.link.close();
            }
            if (phase != STOPPED) w.parked = null;
            w.stopped = phase == STOPPED;
            w.resumed = phase == RESUMED;
            w.consumed = false;
            w.epoch++;
            if (awaitAttach) {
                w.new FirstAttach(a,id).start();
                return;
            }
            // Losing the observer is not losing this Activity. Keep only a weak reference.
            if (phase == LOST) active.remove(id);
            if (ending && phase == LOST && android.os.Build.VERSION.SDK_INT >= 34) {
                w.finishedTask = id;
                w.finishedLife = DualLife.current();
            }
            if (w.host.getBinder().isBinderAlive()) {
                if (ending && phase == LOST) {
                    Message ended = w.message(id, LOST);
                    ended.getData().putString("endedKey", w.document);
                    ended.getData().putString("endedLife", DualLife.current());
                    w.host.send(ended);
                } else w.report(id, phase);
            }
            if (phase == RESUMED && w.measureResume) w.resumePoint("reported");
            if (phase != RESUMED) w.measureResume = false;
        } catch (Exception ignored) { Log.i("MuseDual", "event=watch_failed"); }
    }

    private boolean peerStopped(IBinder peer, Activity current, android.os.Bundle input) {
        for (DualWatch w : active.values()) {
            if (w == this || w.instance != peer || !w.stopped || w.owner == null) continue;
            Activity a = w.owner.get();
            return a != null && a != current && active.get(a.getTaskId()) == w && a.isTaskRoot()
                    && !a.isFinishing() && !a.isDestroyed() && !a.isChangingConfigurations()
                    && w.host.getBinder().isBinderAlive()
                    && TabProbe.originalPeer(input, a.getWindow().getDecorView().getWindowToken());
        }
        return false;
    }

    // This reply can only report progress or failure on the original
    // document channel. It never conveys a challenge or page identifier.
    private void reportBegin(Message request, int detail) {
        try {
            if (document == null || !document.startsWith("ms-space-") ||
                    request.replyTo == null || active.get(request.arg1) != this ||
                    request.arg2 != BActivityThread.getUserId()) return;
            android.os.Bundle in = request.getData();
            IBinder token = in.getBinder("grant");
            if (token == null || resume == null || in.getBinder("resume") != resume ||
                    in.getBinder("process") != process || in.getBinder("instance") != instance ||
                    in.getBinder("observer") != host.getBinder() || !document.equals(in.getString("key")) ||
                    in.getInt("slot",-1) != 0) return;
            Message status = message(request.arg1,detail == 0 ? COLD_STARTED : COLD_FAIL);
            status.getData().putBinder("grant",token);
            status.getData().putBinder("resume",resume);
            status.getData().putInt("slot",0);
            if (detail != 0) status.getData().putInt("stopDetail",detail);
            request.replyTo.send(status);
        } catch (Exception | LinkageError ignored) { Log.i("MuseDual","event=begin_status_failed"); }
    }

    // Answer a one-shot challenge on the guest main thread, without inspecting the screen.
    private boolean check(Message request) {
        if (interrupted && request.what != CHECK) return true;
        if (request.what == COLD_CONTINUE) {
            try { if (coldRun != null) coldRun.continueRead(request); }
            catch (Exception | LinkageError e) { endSeries(); }
            return true;
        }
        if (request.what == COLD_RELEASE) {
            if (coldRun != null) coldRun.release(request);
            return true;
        }
        if (request.what == COLD_COMMIT) {
            try { if (coldRun != null) coldRun.commit(request); }
            catch (Exception | LinkageError e) { endSeries(); }
            return true;
        }
        if (request.what == COLD_BEGIN && request.replyTo != null && android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                Activity a = owner == null ? null : owner.get();
                int id = request.arg1, user = request.arg2;
                android.os.Bundle data = request.getData();
                IBinder grant = data.getBinder("grant");
                InputGuard g = guard;
                long generation = epoch;
                boolean invalidRequest = a == null || consumed || series != null || coldRun != null || !resumed ||
                        g == null || g.ticket != resume || grant == null ||
                        resume == null || resume != data.getBinder("resume") ||
                        data.getInt("slot",-1) < 0 || data.getInt("slot",-1) > 1 ||
                        process != data.getBinder("process") || instance != data.getBinder("instance") ||
                        host.getBinder() != data.getBinder("observer") || document == null ||
                        !document.equals(data.getString("key"));
                if (invalidRequest || !g.current(a)) {
                    Log.i("MuseDual","event=begin_rejected");
                    if (a != null && g != null && !g.newRoot && g.entrance != null &&
                            g.sameWindow(a) && !g.installed())
                        NotificationChecks.client(g.original.getCallback() == g.delegate ?
                                Client.resume_delegate_missed : Client.resume_other_callback);
                    if (!invalidRequest && !g.newRoot && g.parkedResume != null &&
                            guardStop == 0 && !interrupted && backOnly == null &&
                            g.sameWindow(a) && g.initialToken != null && !g.installed() &&
                            g.original.getCallback() != null && g.original.getCallback() != g.delegate &&
                            data.getInt("slot",-1) == 0 && grant.isBinderAlive() &&
                            link != null && !link.ended && link.remote != null && link.remote.isBinderAlive() &&
                            link.remote == data.getBinder("endpoint") && active.get(id) == this &&
                            a.getTaskId() == id && user == BActivityThread.getUserId() &&
                            g.entrance != null && g.entrance.covered()) {
                        long left = data.getLong("end",0) - android.os.SystemClock.elapsedRealtime();
                        if (left > 0 && left <= Budget.DOCUMENT) {
                            consumed = true;
                            releaseGuard();
                            reportBegin(request,16);
                            backOnly = new ParkedBack(a,g,id,user);
                            if (!probe.postDelayed(backOnly,32)) backOnly.close();
                            return true;
                        }
                    }
                    if (!consumed && coldRun == null)
                        reportBegin(request,guardStop != 0 ? guardStop :
                                (a == null || g == null ? 10 : !g.sameWindow(a) ? 9 :
                                        g.original.getCallback() == null ? 15 : !g.current(a) ? 16 : 10));
                    return true;
                }
                g.stopWatchingFocus();
                consumed = true;
                probe.removeCallbacks(g.expire);
                long limit = data.getLong("end",0);
                long left = limit - android.os.SystemClock.elapsedRealtime();
                // Independent of a blocked Looper. Never arm a stale request.
                if (left <= 0 || left > (document.startsWith("ms-space-") ? Budget.DOCUMENT : Budget.HARD) ||
                        !probe.postDelayed(g.expire,left+1000)) {
                    reportBegin(request,11);
                    endSeries();
                    return true;
                }
                measureResume = false;
                age("begin_received");
                Log.i("MuseDualPage","event=begin_queue ms=" +
                        Math.max(0L,android.os.SystemClock.uptimeMillis()-request.getWhen()) +
                        " resume_cpu_ms=" + Math.max(0L,android.os.SystemClock.currentThreadTimeMillis()-resumeCpu));
                Message reply = message(id,COLD_READY);
                reply.getData().putBinder("grant",grant);
                reply.getData().putBinder("resume",resume);
                WindowLink bound = link;
                IBinder endpoint = data.getBinder("endpoint");
                // One predicate for the live check and its diagnostic. No
                // retry or permission comes from the status code.
                java.util.function.IntSupplier invalid = () -> {
                    if (bound == null || bound != link || bound.ended)
                        return linkFailure != 0 ? linkFailure : 17;
                    if (endpoint == null || endpoint != bound.remote || !endpoint.isBinderAlive()) return 18;
                    if (active.get(id) != this || epoch != generation || !resumed || guard != g) return 19;
                    if (!g.sameWindow(a)) return 20;
                    if (!g.installed()) return 21;
                    if (a.getTaskId() != id || owner.get() != a || !host.getBinder().isBinderAlive()) return 22;
                    if (user != BActivityThread.getUserId() || !SpaceTrace.shortcuts() || !grant.isBinderAlive() ||
                            !"com.facebook.aura".equals(BActivityThread.getAppPackageName())) return 23;
                    return 0;
                };
                coldRun = new TabProbe.ColdRun(a,Message.obtain(request),reply,
                    () -> bound != null && bound == link && !bound.ended && bound.remote == null,
                    () -> invalid.getAsInt() == 0,
                    () -> { coldRun = null; if (guard == g) releaseGuard(); });
                coldRun.invalidReason = invalid;
                coldRun.entrance = g.entrance;
                coldRun.parkedResume = g.parkedResume;
                coldRun.newRoot = g.newRoot;
                reportBegin(request,0);
                coldRun.begin();
            } catch (Exception | LinkageError ignored) {
                Log.i("MuseDual","event=begin_error");
                reportBegin(request,12);
                endSeries();
            }
            return true;
        }
        if (request.what == COMMIT_TAB) {
            if (series != null) series.commit(request);
            return true;
        }
        if (request.what == CANCEL_SERIES) {
            IBinder token = request.getData().getBinder("seriesToken");
            if (token == pendingDesktop) pendingDesktop = null;
            if (series != null) series.cancel(token);
            if (guard != null && guard.ticket == token) releaseGuard();
            return true;
        }
        if (request.what == READ_MARKS && request.replyTo != null && android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                Activity a = owner == null ? null : owner.get();
                android.os.Bundle in = request.getData();
                int id = request.arg1, user = request.arg2;
                IBinder ticket = in.getBinder("markTicket");
                long generation = epoch;
                if (a == null || ticket == null || consumed || series != null || guard != null ||
                        !resumed || resume == null || resume != in.getBinder("resume") ||
                        document == null || !document.equals(in.getString("key")) ||
                        process != in.getBinder("process") || instance != in.getBinder("instance") ||
                        host.getBinder() != in.getBinder("observer") || in.containsKey("tapSlot") ||
                        in.containsKey("seriesToken") || !SpaceTrace.shortcuts() ||
                        user != BActivityThread.getUserId() || active.get(id) != this || a.getTaskId() != id ||
                        !"com.facebook.aura".equals(BActivityThread.getAppPackageName())) return true;
                consumed = true;
                startGuard(a,ticket);
                InputGuard g = guard;
                if (g == null || !g.current(a)) { releaseGuard(); return true; }
                probe.removeCallbacks(g.expire);
                probe.postDelayed(g.expire,6500);
                Message reply = message(id,MARKS);
                reply.getData().putBinder("markTicket",ticket);
                reply.getData().putBinder("resume",resume);
                TabProbe.compareMarks(a,Message.obtain(request),reply,() ->
                    active.get(id) == this && epoch == generation && resumed && g.current(a) &&
                    a.getTaskId() == id && owner.get() == a && host.getBinder().isBinderAlive() &&
                    user == BActivityThread.getUserId() && SpaceTrace.shortcuts(),
                    () -> { if (guard == g) releaseGuard(); });
            } catch (Exception | LinkageError ignored) { releaseGuard(); }
            return true;
        }
        if (request.what == READ_TABS && request.replyTo != null && android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                int id = request.arg1;
                long generation = epoch;
                Activity a = owner == null ? null : owner.get();
                if (a == null || consumed || request.getData().getBinder("process") != process
                        || request.getData().getBinder("instance") != instance || document == null
                        || !document.equals(request.getData().getString("key"))
                        || request.getData().getBinder("observer") != host.getBinder()) return true;
                boolean timed = request.getData().containsKey("seriesToken");
                if (timed && (resume == null || resume != request.getData().getBinder("resume"))) return true;
                android.os.Bundle input = request.getData();
                boolean tap = input.containsKey("tapSlot");
                if (tap && !timed) return true;
                IBinder peer = request.getData().getBinder(
                        request.getData().getInt("tapSlot", -1) == 0 ? "second" : "first");
                boolean desktop = input.getInt("returnTest", -1) == 2;
                InputGuard g = guard;
                boolean peerValid = !desktop || peerStopped(peer,a,input);
                if (desktop && (!peerValid || !tap || g == null || g.ticket != input.getBinder("seriesToken")
                        || !g.current(a))) {
                    Message failure = message(id, TABS);
                    failure.getData().putBinder("seriesToken",input.getBinder("seriesToken"));
                    failure.getData().putInt("returnTest",2);
                    failure.getData().putInt("frameIndex",-1);
                    failure.getData().putInt("reason",peerValid ? 2 : 4);
                    request.replyTo.send(failure);
                    return true;
                }
                if (!desktop && g != null) return true;
                consumed = true;
                int user = request.arg2;
                java.util.function.BooleanSupplier live = () -> SpaceTrace.shortcuts()
                        && (!desktop || g.current(a)) && active.get(id) == this && resumed && epoch == generation && owner.get() == a
                        && a.getTaskId() == id && user == BActivityThread.getUserId()
                        && "com.facebook.aura".equals(BActivityThread.getAppPackageName())
                        && host.getBinder().isBinderAlive() && (!tap || peerStopped(peer, a, input));
                if (timed) {
                    series = new TabProbe.Series(a, Message.obtain(request), message(id, TABS),
                            live, () -> { series = null; releaseGuard(); });
                    series.start();
                } else TabProbe.once(a, Message.obtain(request), message(id, TABS), live);
            } catch (Exception | LinkageError ignored) { /* no partial result */ }
            return true;
        }
        if (request.what != CHECK || request.replyTo == null) return true;
        try {
            int id = request.arg1;
            Activity a = owner == null ? null : owner.get();
            IBinder challenge = request.getData().getBinder("exitChallenge");
            if (challenge != null) {
                // Use one task snapshot. The stopped owner can be destroyed
                // before its task id disappears. Only accept the original id
                // or a detached token. The host must still rule out a live
                // document by both id and key before creating a replacement.
                boolean missedFinish = false;
                if (stopped && !resumed && active.get(id) == this &&
                        a != null && !a.isChangingConfigurations() &&
                        (a.isFinishing() || (a.isDestroyed() && !starting && !interrupted))) {
                    int observed = a.getTaskId();
                    missedFinish = (observed == id || observed == -1) && DualLife.current() != null;
                }
                boolean sameEndpoint = SpaceTrace.shortcuts() && android.os.Build.VERSION.SDK_INT >= 34 &&
                        id >= 0 && request.arg2 == BActivityThread.getUserId() &&
                        "com.facebook.aura".equals(BActivityThread.getAppPackageName()) &&
                        document != null && document.startsWith("ms-space-") &&
                        document.equals(request.getData().getString("key")) &&
                        process == request.getData().getBinder("process") &&
                        instance == request.getData().getBinder("instance");
                boolean ended = sameEndpoint && (missedFinish ||
                        (finishedTask == id && finishedLife != null &&
                        finishedLife.equals(DualLife.current()) && !active.containsKey(id)));
                Message result = message(id, LOST);
                // Negative replies carry a separate receipt. It is never an exit proof.
                if (sameEndpoint && !ended) {
                    int status = active.get(id) != this ? 1 : a == null ? 2 :
                            a.isChangingConfigurations() ? 3 : a.isDestroyed() ? 4 :
                            resumed ? 5 : starting ? 6 : interrupted ? 7 : stopped ? 8 : 9;
                    result.getData().putInt("exitStatus",status);
                    result.getData().putBinder("exitReceipt",challenge);
                }
                if (ended) {
                    if (missedFinish) {
                        finishedLife = DualLife.current();
                        finishedTask = id;
                        active.remove(id);
                        endSeries();
                    }
                    result.getData().putBinder("exitChallenge",challenge);
                    result.getData().putString("endedKey",document);
                    result.getData().putString("endedLife",finishedLife);
                }
                request.replyTo.send(result);
                return true;
            }
            boolean ok = SpaceTrace.shortcuts() && stopped && active.get(id) == this
                    && request.arg2 == BActivityThread.getUserId()
                    && "com.facebook.aura".equals(BActivityThread.getAppPackageName())
                    && a != null && !a.isDestroyed() && !a.isFinishing() && !a.isChangingConfigurations()
                    && a.getTaskId() == id && a.isTaskRoot();
            IBinder replacement = request.getData().getBinder("observer");
            // Rejoining the original observer is a separate transaction. Neither
            // a bare CHECK nor an observer change may arm a navigation attempt.
            if (interrupted) {
                String expected = request.getData().getString("savedLife");
                ok = ok && !starting && expected != null && expected.equals(DualLife.current()) &&
                        (replacement != null || request.getData().getBinder("repairTicket") != null) &&
                        request.getData().getBinder("desktopTicket") == null;
            }
            if (replacement != null) {
                ok = ok && replacement.isBinderAlive() && process == request.getData().getBinder("process")
                        && instance == request.getData().getBinder("instance")
                        && document != null && document.equals(request.getData().getString("key"));
                if (ok) host = new Messenger(replacement);
            }
            pendingDesktop = null;
            IBinder key = request.getData().getBinder("desktopTicket");
            if (ok && key != null && replacement == null && android.os.Build.VERSION.SDK_INT >= 34
                    && process == request.getData().getBinder("process")
                    && instance == request.getData().getBinder("instance")) {
                pendingDesktop = key;
                pendingUntil = android.os.SystemClock.elapsedRealtime() + 3500;
            }
            repairTicket = null;
            IBinder retry = request.getData().getBinder("repairTicket");
            if (retry != null) {
                ok = ok && replacement == null && key == null && link == null && guard == null &&
                        android.os.Build.VERSION.SDK_INT >= 34 && document != null && document.startsWith("ms-space-") &&
                        document.equals(request.getData().getString("key")) && retry.isBinderAlive() &&
                        host.getBinder() == request.getData().getBinder("repairOwner") &&
                        process == request.getData().getBinder("process") && instance == request.getData().getBinder("instance");
                if (ok) {
                    repairTicket = retry;
                    repairUntil = android.os.SystemClock.elapsedRealtime() + 3500;
                }
            }
            Message reply = message(id, ok ? CONFIRMED : LOST);
            if (ok && retry != null) reply.getData().putBinder("repairTicket",retry);
            if (ok && request.getData().getInt("lifeCheck",0) == 1 && android.os.Build.VERSION.SDK_INT >= 34) {
                String life = DualLife.hold();
                if (life != null) reply.getData().putString("guestLife", life);
            }
            request.replyTo.send(reply);
        } catch (Exception ignored) { Log.i("MuseDual", "event=check_failed"); }
        return true;
    }

    private Message message(int id, int phase) {
        Message m = Message.obtain(null, phase, id, BActivityThread.getUserId());
        if (phase == RESUMED) m.getData().putBinder("resume", resume);
        m.getData().putBinder("instance", instance);
        m.getData().putBinder("process", process);
        return m;
    }

    private boolean report(int id, int phase) {
        try {
            host.send(message(id, phase));
            return true;
        } catch (Exception ignored) { return false; }
    }
}
