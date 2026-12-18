package top.niunaijun.blackbox.fake.service;

import android.app.job.JobInfo;
import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.Method;

import black.android.app.job.BRIJobSchedulerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.Slog;


public class IJobServiceProxy extends BinderInvocationStub {
    public static final String TAG = "JobServiceStub";

    public IJobServiceProxy() {
        super(BRServiceManager.get().getService(Context.JOB_SCHEDULER_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder jobScheduler = BRServiceManager.get().getService("jobscheduler");
        return BRIJobSchedulerStub.get().asInterface(jobScheduler);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    /**
     * Handles both pre-Android 14 schedule(JobInfo) and Android 14+ schedule(String namespace, JobInfo).
     */
    @ProxyMethod("schedule")
    public static class Schedule extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return scheduleJobCommon(who, method, args);
        }
    }

    @ProxyMethod("enqueue")
    public static class Enqueue extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return scheduleJobCommon(who, method, args);
        }
    }

    private static Object scheduleJobCommon(Object who, Method method, Object[] args) {
        if (args == null || args.length == 0) {
            return 0;
        }
        int jobIndex = findJobInfoIndex(args);
        if (jobIndex < 0) {
            return 0;
        }
        JobInfo jobInfo = (JobInfo) args[jobIndex];
        if (jobInfo != null && jobInfo.getService() != null
                && top.niunaijun.blackbox.core.GmsCore.isBlockedGmsBloatService(
                        jobInfo.getService().getPackageName(), jobInfo.getService().getClassName())) {
            Slog.d(TAG, "Skipping non-essential job: " + jobInfo.getService());
            return 0;
        }
        try {
            JobInfo proxyJobInfo = BlackBoxCore.getBJobManager().schedule(jobInfo);
            if (proxyJobInfo == null) {
                return 0;
            }
            args[jobIndex] = proxyJobInfo;
            return method.invoke(who, args);
        } catch (Throwable e) {
            Slog.w(TAG, method.getName() + " failed for " + jobInfo.getService() + ": " + e.getMessage());
            return 0;
        }
    }

    private static int findJobInfoIndex(Object[] args) {
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof JobInfo) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Handles both pre-Android 14 cancel(int jobId) and Android 14+ cancel(String namespace, int jobId).
     */
    @ProxyMethod("cancel")
    public static class Cancel extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        if (args[i] instanceof Integer) {
                            int jobId = (Integer) args[i];
                            args[i] = BlackBoxCore.getBJobManager()
                                    .cancel(BActivityThread.getAppConfig().processName, jobId);
                            break;
                        }
                    }
                }
                return method.invoke(who, args);
            } catch (Throwable e) {
                Slog.w(TAG, "Cancel job failed: " + e.getMessage());
                return null;
            }
        }
    }

    @ProxyMethod("cancelAll")
    public static class CancelAll extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                BlackBoxCore.getBJobManager().cancelAll(BActivityThread.getAppConfig().processName);
                return method.invoke(who, args);
            } catch (Throwable e) {
                Slog.w(TAG, "CancelAll jobs failed: " + e.getMessage());
                return null;
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
