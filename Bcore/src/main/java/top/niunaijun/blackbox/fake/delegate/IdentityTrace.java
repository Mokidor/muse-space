package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicInteger;

import top.niunaijun.blackbox.SpaceTrace;

/**
 * Anonymous, process-local observation of an existing Space delivery. No target names,
 * request arguments, exception objects or identity values enter the recorder.
 * A window identifies a delivery, NOT a proof of causation for surrounding PM calls.
 */
public final class IdentityTrace {
    public enum Op { pkg, app, reverse }
    public enum Source { unknown, service, platform, local, fallback }
    public enum Fault { none, unavailable, remote, other }
    private static final int LIMIT = 128;
    private static final int TTL = 3000;
    private static final AtomicInteger next = new AtomicInteger();
    private static final ThreadLocal<Call> active = new ThreadLocal<>();
    private static volatile IdentityTrace current;

    private final WeakReference<Activity> owner;
    private final WeakReference<Thread> delivery = new WeakReference<>(Thread.currentThread());
    private final int id = next.incrementAndGet();
    private final long start = SystemClock.elapsedRealtime();
    private WeakReference<Thread> reader;
    private int seq, started, finished;
    private boolean returned, closed, overflow;

    private IdentityTrace(Activity a) { owner = new WeakReference<>(a); }

    // Caller has already matched the existing debug gate, application and VIEW.
    static synchronized IdentityTrace open(Activity a, String phase, boolean sender) {
        if (!SpaceTrace.enabled()) return null;
        try {
            if (current != null) current.finish("replace");
            IdentityTrace t = new IdentityTrace(a);
            current = t;
            t.emit("open phase=" + ("create".equals(phase) ? "create" : "newintent")
                    + " sender=" + sender + " scope=process ttl=3000 limit=128");
            if (!new Handler(Looper.getMainLooper()).postDelayed(t::expire, TTL))
                t.emit("timer=unavailable");
            return t;
        } catch (Throwable ignored) { current = null; return null; }
    }

    static synchronized void end(Activity a) {
        IdentityTrace t = current;
        if (t != null && t.owner.get() == a) t.finish("lifecycle");
    }

    private synchronized void expire() { finish("timeout"); }

    private synchronized void finish(String reason) {
        if (closed) return;
        closed = true;
        if (current == this) current = null;
        emit("end reason=" + reason + " started=" + started + " finished=" + finished
                + " overflow=" + overflow + " anchor=" + (reader != null));
    }

    private boolean live() {
        if (closed || current != this || !SpaceTrace.enabled()) return false;
        if (SystemClock.elapsedRealtime() - start >= TTL) { finish("timeout"); return false; }
        return owner.get() != null;
    }

    private void emit(String fields) {
        try {
            Log.i("MuseIdentity", "v=1 win=" + id + " n=" + (++seq)
                    + " ms=" + (SystemClock.elapsedRealtime() - start) + " " + fields);
        } catch (Throwable ignored) { /* never affect the observed call */ }
    }

    synchronized void anchor(boolean packageGetter) {
        try {
            if (!live() || reader != null) return;
            reader = new WeakReference<>(Thread.currentThread());
            emit("anchor getter=" + (packageGetter ? "package" : "other") + " lane=" + lane());
        } catch (Throwable ignored) { }
    }

    synchronized void reply(String category) {
        try {
            if (!live()) return;
            switch (category) {
                case "container": case "muse": case "other": case "absent": case "noReply":
                    emit("reply creator=" + category); break;
                default: emit("reply creator=unknown");
            }
        } catch (Throwable ignored) { }
    }

    // Reuse creator1's existing positive match only. Missing match has no negative meaning.
    void hostMatch(boolean application) {
        try {
            Call c = active.get();
            if (c != null && c.window == this && c.op == (application ? Op.app : Op.pkg))
                c.host = true;
        } catch (Throwable ignored) { }
    }

    synchronized void callbackEnd() {
        try {
            if (live()) { returned = true; emit("callback_end"); }
        } catch (Throwable ignored) { }
    }

    private String lane() {
        Thread now = Thread.currentThread();
        if (now == delivery.get()) return "delivery";
        return reader != null && reader.get() == now ? "reader" : "other";
    }

    public static Call begin(Op op, boolean client) {
        IdentityTrace t = current;
        if (t == null) return null;
        try {
            synchronized (t) {
                if (!t.live()) return null;
                Call parent = active.get();
                // The inner service wrapper supplies the provenance of the outer proxy result.
                if (client && parent != null && !parent.client && parent.window == t
                        && parent.op == op && parent.source == Source.unknown) {
                    parent.source = Source.service;
                    return null;
                }
                if (t.started >= LIMIT) { t.overflow = true; return null; }
                Call c = new Call(t, op, client, parent);
                active.set(c);
                return c;
            }
        } catch (Throwable ignored) { return null; }
    }

    // Mark at the existing return branches, never infer a fallback from missing fields.
    public static void mark(Op op, Source source, Fault error) {
        try {
            Call c = active.get();
            if (c != null && c.op == op) { c.source = source; c.error = error; }
        } catch (Throwable ignored) { }
    }

    public static final class Call {
        private final Call previous;
        private final IdentityTrace window;
        private final Op op;
        private final boolean client;
        private final String entry;
        private boolean host;
        private Source source;
        private Fault error = Fault.none;

        private Call(IdentityTrace t, Op kind, boolean direct, Call parent) {
            previous = parent; window = t; op = kind; client = direct;
            source = direct ? Source.service : Source.unknown;
            entry = "query q=" + (++t.started) + " op=" + op + " via=" + (client ? "client" : "proxy")
                    + " lane=" + t.lane() + " at=" + (t.returned ? "post" : "callback")
                    + " seen=" + (t.reader != null);
        }

        public void done(boolean completed, Object result) {
            try {
                if (previous == null) active.remove(); else active.set(previous);
                synchronized (window) {
                    if (!window.live()) return;
                    String state = !completed ? "threw" : result == null ? "null"
                            : op != Op.reverse ? "present" : !(result instanceof String[]) ? "unknown"
                            : ((String[])result).length == 0 ? "empty" : "nonempty";
                    String fields = entry + " target=" + (host ? "host" : "unknown")
                            + " src=" + source + " cause=" + error + " result=" + state;
                    if (op == Op.pkg && completed && result instanceof PackageInfo)
                        fields += material((PackageInfo)result);
                    window.finished++;
                    window.emit(fields);
                }
            } catch (Throwable ignored) { }
        }
    }

    // Only array availability/length from the already returned PackageInfo. No
    // package manager call, certificate inspection, trust verdict or signer values.
    private static String availability(Object[] items) {
        return items == null ? "absent" : items.length == 0 ? "empty" : "present";
    }

    @SuppressWarnings("deprecation")
    private static String material(PackageInfo info) {
        String legacy = "unknown", modern = "unknown";
        try { legacy = availability(info.signatures); } catch (Throwable ignored) { }
        try {
            modern = Build.VERSION.SDK_INT < 28 ? "unsupported" : info.signingInfo == null
                    ? "absent" : availability(info.signingInfo.getApkContentsSigners());
        } catch (Throwable ignored) { }
        return " legacy=" + legacy + " modern=" + modern;
    }
}
