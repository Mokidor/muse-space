package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;

import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.app.BActivityThread;

/** Observe existing synchronous framework calls only. Never request sender info ourselves. */
public final class SpaceSenderScope implements AutoCloseable {
    private static final ThreadLocal<SpaceSenderScope> active = new ThreadLocal<>();
    private final SpaceSenderScope previous;
    private final String phase;
    private final int user;
    private final IBinder target;
    private IdentityTrace trace;
    private int calls, same, creator, otherGetter, unknown;

    private SpaceSenderScope(String phase, IBinder target) {
        this.phase = phase;
        this.target = target;
        user = BActivityThread.getUserId();
        previous = active.get();
        active.set(this);
    }

    static SpaceSenderScope begin(Activity a, String phase, Intent incoming) {
        if (!SpaceTrace.enabled() || !"com.facebook.aura".equals(BActivityThread.getAppPackageName())
                || !a.getClass().getName().endsWith(".AuraMainActivity")) return null;
        Intent i = "create".equals(phase) ? a.getIntent() : incoming;
        if ("resume".equals(phase)) return new SpaceSenderScope(phase, null);
        SpaceLookupWindow.end(a);
        if (!SpaceIntentProbe.matches(i)) return null;
        IBinder binder = sender(i);
        IdentityTrace trace = SpaceLookupWindow.open(a, binder, phase);
        SpaceSenderScope scope = new SpaceSenderScope(phase, binder);
        scope.trace = trace;
        return scope;
    }

    @SuppressWarnings("deprecation")
    private static IBinder sender(Intent i) {
        try {
            Bundle b = new Intent(i).getExtras();
            Object value = b == null ? null : b.get("_ci_");
            if (!(value instanceof PendingIntent)) return null;
            // AOSP IntentSender.writeToParcel writes the target binder. Local round trip only.
            Parcel parcel = Parcel.obtain();
            try {
                ((PendingIntent) value).getIntentSender().writeToParcel(parcel, 0);
                parcel.setDataPosition(0);
                return parcel.readStrongBinder();
            } finally {
                parcel.recycle();
            }
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public static SpaceLookupWindow observe(Object[] args) {
        if (!SpaceTrace.enabled()) return null;
        SpaceSenderScope s = active.get();
        try {
            SpaceLookupWindow match = SpaceLookupWindow.sender(args, s == null ? "outside" : s.phase);
            if (s != null) count(s, args);
            return match;
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static void count(SpaceSenderScope s, Object[] args) {
        try {
            if (s.user != BActivityThread.getUserId()) return;
            s.calls++;
            if (s.target == null || args == null || args.length == 0 || !(args[0] instanceof IInterface)
                    || ((IInterface) args[0]).asBinder() != s.target) return;
            s.same++;
            // Inspect locally. Never save frames, names, tokens or query results.
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                if (!"android.app.PendingIntent".equals(frame.getClassName())) continue;
                switch (frame.getMethodName()) {
                    case "getCreatorUid": case "getCreatorPackage": case "getCreatorUserHandle":
                        s.creator++; return;
                    case "isImmutable": case "isActivity": case "isService":
                    case "isForegroundService": case "isBroadcast":
                        s.otherGetter++; return;
                }
            }
            s.unknown++;
        } catch (RuntimeException | LinkageError ignored) { }
    }

    @Override public void close() {
        if (trace != null) trace.callbackEnd();
        if (previous == null) active.remove(); else active.set(previous);
        if (user != BActivityThread.getUserId()) return;
        SpaceTrace.event("com.facebook.aura", user, "sender." + phase + " target=" + (target != null)
                + " calls=" + calls + " same=" + same + " creatorGetter=" + creator
                + " otherGetter=" + otherGetter + " unknown=" + unknown, null);
    }
}
