package top.niunaijun.blackbox.core.system;

import android.app.ActivityManager;
import android.os.Process;
import java.util.List;
import java.util.Map;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualPause;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.proxy.ProxyManifest;

/** Local ownership checks. No guest transaction, including when validating a frozen process. */
final class MuseProcesses {
    static final String PKG = "com.facebook.aura";

    static final class Target {
        final ProcessRecord record;
        final boolean fresh;
        Target(ProcessRecord record, boolean fresh) {
            this.record = record;
            this.fresh = fresh;
        }
    }

    static boolean installed(int user, String scope) {
        return scope != null && scope.equals(DualPause.ownerOf(user))
                && BPackageManagerService.get().isInstalled(PKG, user);
    }

    static boolean isMain(ProcessRecord r, int user) {
        return r.userId == user && PKG.equals(r.processName) && PKG.equals(r.getPackageName());
    }

    static boolean removeExact(Map<Integer, Map<String, ProcessRecord>> map, int key, ProcessRecord old) {
        Map<String, ProcessRecord> group = map.get(key);
        if (group == null || group.get(old.processName) != old) return false;
        group.remove(old.processName);
        if (group.isEmpty()) map.remove(key);
        return true;
    }

    static List<ActivityManager.RunningAppProcessInfo> snapshot() {
        ActivityManager am = BlackBoxCore.getContext().getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> running = am.getRunningAppProcesses();
        if (running != null) for (ActivityManager.RunningAppProcessInfo p : running) {
            if (p.pid == Process.myPid() && p.uid == Process.myUid()) return running;
        }
        return null;
    }

    static int vacant(int user, List<ProcessRecord> records, List<ActivityManager.RunningAppProcessInfo> os) {
        if (os == null) return -1;
        boolean[] used = new boolean[ProxyManifest.FREE_COUNT];
        for (ProcessRecord r : records) {
            if (isMain(r, user) || r.bpid < 0 || r.bpid >= used.length) return -1;
            used[r.bpid] = true;
        }
        for (int i = 0; i < used.length; i++) {
            if (used[i]) continue;
            String name = ProxyManifest.getProcessName(i);
            boolean present = false;
            for (ActivityManager.RunningAppProcessInfo p : os) if (name.equals(p.processName)) present = true;
            if (!present) return i;
        }
        return -1;
    }

    static boolean matches(ProcessRecord record, int user, List<ProcessRecord> records,
                           List<ActivityManager.RunningAppProcessInfo> os) {
        if (os == null || !isMain(record, user) || record.bpid < 0 || record.bpid >= ProxyManifest.FREE_COUNT
                || record.pid <= 0 || record.bActivityThread == null
                || !record.bActivityThread.asBinder().isBinderAlive()) return false;
        int known = 0, actual = 0;
        for (ProcessRecord r : records) {
            if (r == record) known++;
            else if (isMain(r, user) || r.bpid == record.bpid || r.pid == record.pid) return false;
        }
        String name = ProxyManifest.getProcessName(record.bpid);
        for (ActivityManager.RunningAppProcessInfo p : os) {
            if (record.pid != p.pid && !name.equals(p.processName)) continue;
            if (record.pid != p.pid || !name.equals(p.processName) || p.uid != Process.myUid()) return false;
            actual++;
        }
        return actual == 1 && known == 1;
    }
}
