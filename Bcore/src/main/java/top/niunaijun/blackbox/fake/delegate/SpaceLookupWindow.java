package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.IInterface;
import android.os.SystemClock;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.app.BActivityThread;

/** Correlate the first observed sender lookup with later package lookups.
 * Time and thread proximity do not prove that either query decided the route. */
public final class SpaceLookupWindow {
    private static volatile SpaceLookupWindow current;
    private IdentityTrace trace;
    private final int user = BActivityThread.getUserId();
    private final long start = SystemClock.elapsedRealtime();
    private final WeakReference<Activity> owner;
    private final WeakReference<IBinder> target;
    private final String phase;
    private final AtomicBoolean firstPackage = new AtomicBoolean();
    private final AtomicBoolean firstApplication = new AtomicBoolean();
    private volatile WeakReference<Thread> reader;

    private SpaceLookupWindow(Activity a, IBinder binder, String phase) {
        owner = new WeakReference<>(a);
        target = new WeakReference<>(binder);
        this.phase = phase;
    }

    static IdentityTrace open(Activity a, IBinder binder, String phase) {
        IdentityTrace trace = IdentityTrace.open(a, phase, binder != null);
        SpaceLookupWindow w = binder == null ? null : new SpaceLookupWindow(a, binder, phase);
        if (w != null) w.trace = trace;
        current = w;
        return trace;
    }

    static void end(Activity a) {
        IdentityTrace.end(a);
        SpaceLookupWindow w = current;
        if (w != null && w.owner.get() == a) current = null;
    }

    private boolean live() {
        return SpaceTrace.enabled() && current == this && SystemClock.elapsedRealtime() - start < 3000
                && owner.get() != null && user == BActivityThread.getUserId()
                && "com.facebook.aura".equals(BActivityThread.getAppPackageName());
    }

    static SpaceLookupWindow sender(Object[] args, String callback) {
        SpaceLookupWindow w = current;
        if (w == null || w.reader != null || !w.live() || args == null || args.length == 0
                || !(args[0] instanceof IInterface)) return null;
        IBinder target = w.target.get();
        if (target == null || target != ((IInterface)args[0]).asBinder()) return null;
        synchronized (w) {
            if (w.reader != null || !w.live()) return null;
            w.reader = new WeakReference<>(Thread.currentThread());
        }
        String getter = "unknown";
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            if (!"android.app.PendingIntent".equals(f.getClassName())) continue;
            switch (f.getMethodName()) {
                case "getCreatorPackage": getter = "package"; break;
                case "getCreatorUid": getter = "uid"; break;
                case "getCreatorUserHandle": getter = "user"; break;
                case "isImmutable": case "isActivity": case "isService":
                case "isForegroundService": case "isBroadcast": getter = "other"; break;
                default: continue;
            }
            break;
        }
        if (w.trace != null) w.trace.anchor("package".equals(getter));
        w.record("sender callback=" + callback + " getter=" + getter);
        return "package".equals(getter) ? w : null;
    }

    // Classify only the result of the existing matching getCreatorPackage call.
    // AOSP 17 ActivityManager.PendingIntentInfo writes String, int, boolean, int.
    // Never call a PendingIntent getter, change the reply, or log raw metadata.
    public void creatorResult(Object info) {
        try {
            if (!live() || reader == null || reader.get() != Thread.currentThread()) return;
            String category = creatorClass(info);
            record("creator=" + category);
            if (trace != null) trace.reply(category);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private static String creatorClass(Object info) {
        if (info == null) return "noReply";
        if (Build.VERSION.SDK_INT != 37 || !(info instanceof Parcelable)
                || !"android.app.ActivityManager$PendingIntentInfo".equals(info.getClass().getName())) {
            return "unknown";
        }
        Parcel copy = Parcel.obtain();
        try {
            ((Parcelable) info).writeToParcel(copy, 0);
            copy.setDataPosition(0);
            String pkg = copy.readString();
            if (copy.dataAvail() != 12) return "unknown";
            if (pkg == null) return "absent";
            if (pkg.equals(BlackBoxCore.getHostPkg())) return "container";
            return "com.facebook.aura".equals(pkg) ? "muse" : "other";
        } catch (RuntimeException | LinkageError ignored) {
            return "unknown";
        } finally {
            copy.recycle();
        }
    }

    public static void packageLookup(String pkg, boolean application, boolean found) {
        SpaceLookupWindow w = current;
        if (w == null || w.reader == null || w.reader.get() != Thread.currentThread()) return;
        try {
            if (!w.live() || pkg == null || !pkg.equals(BlackBoxCore.getHostPkg())) return;
            if (w.trace != null) w.trace.hostMatch(application);
            AtomicBoolean seen = application ? w.firstApplication : w.firstPackage;
            if (seen.compareAndSet(false, true)) {
                w.record((application ? "hostApplication" : "hostPackage") + " found=" + found);
            }
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private void record(String event) {
        if (live()) SpaceTrace.event("com.facebook.aura", user,
                "lookup." + phase + " " + event + " ms=" + (SystemClock.elapsedRealtime() - start), null);
    }
}
