package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcelable;

import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.app.BActivityThread;

/** Debug-only comparison. Never log payloads, identifiers or exception text. */
public final class SpaceIntentProbe {
    private static final String MUSE = "com.facebook.aura";

    static boolean matches(Intent i) {
        return SpaceTrace.enabled() && MUSE.equals(BActivityThread.getAppPackageName())
                && i != null && Intent.ACTION_VIEW.equals(i.getAction())
                && i.getComponent() != null && MUSE.equals(i.getComponent().getPackageName())
                && i.getComponent().getClassName().endsWith(".AuraMainActivity")
                && i.getDataString() != null && i.getDataString().startsWith("https://agent.meta.ai/space/");
    }

    public static void sending(Intent i) {
        if (matches(i)) inspect("send", i);
    }

    static void creating(Activity a) {
        if (SpaceTrace.enabled() && a.getClass().getName().endsWith(".AuraMainActivity")
                && matches(a.getIntent())) inspect("create", a.getIntent());
    }

    static Intent forDelivery(Activity a, Intent i) {
        if (!matches(i) || !a.getClass().getName().endsWith(".AuraMainActivity")) return i;
        inspect("receive", i);
        // Mirror only the Intent copy from Instrumentation's ReferrerIntent overload.
        // Leave framework caller state and the application's current Intent alone.
        Intent delivered = isWrapper(i) ? new Intent(i) : i;
        inspect("deliver", delivered);
        return delivered;
    }

    private static boolean isWrapper(Intent i) {
        return "com.android.internal.content.ReferrerIntent".equals(i.getClass().getName());
    }

    @SuppressWarnings("deprecation")
    private static void inspect(String stage, Intent i) {
        String wrap = isWrapper(i) ? "referrer" : i.getClass() == Intent.class ? "plain" : "other";
        String loader = "none", type = "absent";
        try {
            Bundle b = new Intent(i).getExtras();
            if (b != null) {
                ClassLoader cl = b.getClassLoader();
                loader = cl == null ? "none" : BActivityThread.getApplication() != null
                        && cl == BActivityThread.getApplication().getClassLoader() ? "guest" : "other";
                if (b.containsKey("_ci_")) {
                    Object value = b.get("_ci_");
                    if (value instanceof PendingIntent) {
                        type = "pending";
                    } else {
                        type = value == null ? "null" : value instanceof Intent ? "intent"
                                : value instanceof Bundle ? "bundle" : value instanceof String ? "string"
                                : value instanceof Parcelable ? "parcelable" : "other";
                    }
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            type = "unreadable";
        }
        SpaceTrace.event(MUSE, BActivityThread.getUserId(), "envelope." + stage + " wrap=" + wrap
                + " loader=" + loader + " ciType=" + type, null);
    }
}
