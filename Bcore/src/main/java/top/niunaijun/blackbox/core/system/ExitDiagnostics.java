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
 * descriptions, traces, process names, non-signal status, PID or UID in the report. */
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
                try {
                    publish(BlackBoxCore.getContext(),pid,ProxyManifest.getProcessName(slot),start,end,user,label);
                } catch (RuntimeException | LinkageError unavailable) {
                    NotificationChecks.process(Event.exit_unknown,user,label);
                }
            }, 1600, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {}
    }

    @android.annotation.TargetApi(30)
    static void publish(Context ctx,int pid,String name,long start,long end,int user,int label) {
        ApplicationExitInfo row = unique(ctx,pid,name,start,end);
        Event event = row == null ? Event.exit_unknown : classify(row.getReason());
        if (event == Event.exit_signal) {
            // getStatus is a signal number only for REASON_SIGNALED. Never
            // interpret an app-defined exit code as a signal.
            int signal = 0;
            try { signal = row.getStatus(); } catch (RuntimeException | LinkageError ignored) {}
            NotificationChecks.signal(user,label,signal);
        } else {
            NotificationChecks.process(event,user,label);
            if (event == Event.exit_native && Build.VERSION.SDK_INT >= 31 && row != null) {
                Event summary = Event.native_unavailable;
                Event[] where = new Event[1];
                try (java.io.InputStream trace = row.getTraceInputStream()) {
                    summary = NativeSummary.read(trace,pid,Process.myUid(),where);
                } catch (java.io.IOException | RuntimeException | LinkageError ignored) {}
                NotificationChecks.process(summary,user,label);
                if (where[0] != null) NotificationChecks.process(where[0],user,label);
            }
        }
    }

    @android.annotation.TargetApi(30)
    static ApplicationExitInfo unique(Context ctx,int pid,String name,long start,long end) {
        if (end < start || pid <= 0 || name == null) return null;
        ApplicationExitInfo found = null;
        for (ApplicationExitInfo row : ctx.getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(ctx.getPackageName(),pid,8)) {
            long when = row.getTimestamp();
            if (row.getPid()!=pid || row.getRealUid()!=Process.myUid() ||
                    !name.equals(row.getProcessName()) || when < start ||
                    when < end-12000L || when > end+1000L) continue;
            if (found != null) return null;
            found = row;
        }
        return found;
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
