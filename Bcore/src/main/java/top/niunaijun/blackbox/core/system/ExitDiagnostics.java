package top.niunaijun.blackbox.core.system;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Process;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;
import top.niunaijun.blackbox.proxy.ProxyManifest;

/** Runs in the host service after an exact main-process removal. Never retain
 * descriptions, traces, process names, exit status, PID or UID in the report. */
final class ExitDiagnostics {
    private static final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r,"MuseExitCheck"));

    static void ended(ProcessRecord p) {
        final long end = System.currentTimeMillis();
        final long start = p.recordCreated;
        final int pid = p.pid, user = p.userId, label = p.diagnosticNumber, slot = p.bpid;
        NotificationChecks.process(Event.main_ended,user,label);
        if (Build.VERSION.SDK_INT < 30 || pid <= 0 || slot < 0) {
            NotificationChecks.process(Event.exit_unknown,user,label);
            return;
        }
        try {
            worker.schedule(() -> {
                Event result = Event.exit_unknown;
                try {
                    Context ctx = BlackBoxCore.getContext();
                    int reason = lookup(ctx, pid, ProxyManifest.getProcessName(slot), start, end);
                    result = classify(reason);
                } catch (RuntimeException | LinkageError ignored) {}
                NotificationChecks.process(result,user,label);
            }, 1600, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {}
    }

    @android.annotation.TargetApi(30)
    static int lookup(Context ctx,int pid,String name,long start,long end) {
        if (end < start || pid <= 0 || name == null) return -1;
        int reason = -1;
        for (ApplicationExitInfo row : ctx.getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(ctx.getPackageName(),pid,8)) {
            long when = row.getTimestamp();
            if (row.getPid()!=pid || row.getRealUid()!=Process.myUid() ||
                    !name.equals(row.getProcessName()) || when < start ||
                    when < end-12000L || when > end+1000L) continue;
            if (reason != -1) return -1;
            reason = row.getReason();
        }
        return reason;
    }

    @android.annotation.TargetApi(30)
    static Event classify(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH: return Event.exit_crash;
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return Event.exit_native;
            case ApplicationExitInfo.REASON_ANR: return Event.exit_anr;
            case ApplicationExitInfo.REASON_LOW_MEMORY: return Event.exit_memory;
            case ApplicationExitInfo.REASON_SIGNALED: return Event.exit_signal;
            case ApplicationExitInfo.REASON_USER_REQUESTED:
            case ApplicationExitInfo.REASON_USER_STOPPED: return Event.exit_user;
            case ApplicationExitInfo.REASON_EXIT_SELF: return Event.exit_self;
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return Event.exit_dependency;
            default: return reason<=0 ? Event.exit_unknown : Event.exit_other;
        }
    }
}
