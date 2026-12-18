package top.niunaijun.blackbox.core.system.am;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import java.util.List;
import java.util.UUID;

/** The document is the container's. The guest receives its normal public launcher intent. */
final class DualLaunch {
    static ActivityInfo select(List<ResolveInfo> matches) {
        if (matches == null || matches.size() != 1 || matches.get(0) == null) return null;
        ActivityInfo a = matches.get(0).activityInfo;
        if (a == null || !a.enabled || !a.exported || a.permission != null
                || !"com.facebook.aura".equals(a.packageName) || !a.packageName.equals(a.processName)
                || a.name == null || !a.name.endsWith(".AuraMainActivity")
                || a.launchMode != ActivityInfo.LAUNCH_SINGLE_TOP) return null;
        return a;
    }

    static Intent document(Intent proxy) {
        proxy.setIdentifier("ms-dual-" + UUID.randomUUID());
        proxy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS);
        return proxy;
    }
}
