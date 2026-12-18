package top.niunaijun.blackbox;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;

/**
 * Release host gate. Slot ownership, live task identity and opt-in grants are
 * checked separately on each request. No debug file, salt or trace writer.
 */
public final class SpaceTrace {
    private SpaceTrace() {}
    private static volatile boolean shortcuts;
    private static volatile boolean dualBind;

    public static void init(Context host) {
        shortcuts = "com.local.musespace".equals(host.getPackageName())
                && (host.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0;
    }

    public static boolean shortcuts() { return shortcuts; }

    // A verified dual launch may omit the old artificial visibility marker.
    // A normal launch keeps the original presence behavior.
    public static void dualBind() { dualBind = shortcuts; }
    public static boolean skipPresence() { return shortcuts && dualBind; }

    // The diagnostic-only instrumentation and daemon controls stay disabled.
    public static boolean enabled() { return false; }
    public static void event(String pkg, int user, String stage, Intent intent) {}
    public static void application(String pkg, String process, int user, boolean before) {}
    public static void activity(Activity a, String phase, Intent incoming, boolean restored) {}
}
