package top.niunaijun.blackbox.core.system;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualPause;
import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.core.IBActivityThread;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.notification.BNotificationManagerService;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.proxy.BProxyManagerService;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ApplicationThreadCompat;
import top.niunaijun.blackbox.utils.compat.BundleCompat;
import top.niunaijun.blackbox.utils.provider.ProviderCall;


public class BProcessManagerService implements ISystemService {
    public static final String TAG = "BProcessManager";

    public static BProcessManagerService sBProcessManagerService = new BProcessManagerService();
    private final Map<Integer, Map<String, ProcessRecord>> mProcessMap = new HashMap<>();
    private final List<ProcessRecord> mPidsSelfLocked = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Object mProcessLock = new Object();

    public static BProcessManagerService get() {
        return sBProcessManagerService;
    }

    public ProcessRecord startProcessLocked(String packageName, String processName, int userId, int bpid, int callingPid) {
        ApplicationInfo info = BPackageManagerService.get().getApplicationInfo(packageName, 0, userId);
        if (info == null)
            return null;
        ProcessRecord app;
        int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
        synchronized (mProcessLock) {
            Map<String, ProcessRecord> bProcess = mProcessMap.get(buid);

            if (bProcess == null) {
                bProcess = new HashMap<>();
            }
            if (bpid == -1) {
                app = bProcess.get(processName);
                if (app != null) {
                    if (app.initLock != null) {
                        app.initLock.block();
                    }
                    if (app.bActivityThread != null) {
                        if (app.bActivityThread.asBinder().isBinderAlive()) return app;
                        onProcessDie(app);
                    }
                }
                bpid = getUsingBPidL();
                Slog.d(TAG, "init bUid = " + buid + ", bPid = " + bpid);
            }
            if (bpid == -1) {
                throw new RuntimeException("No processes available");
            }
            app = new ProcessRecord(info, processName);
            app.uid = Process.myUid();
            app.bpid = bpid;
            app.buid = BPackageManagerService.get().getAppId(packageName);
            app.callingBUid = getBUidByPidOrPackageName(callingPid, packageName);
            app.userId = userId;
            if (SpaceTrace.shortcuts() && MuseProcesses.isMain(app, userId))
                app.museOwner = DualPause.ownerOf(userId);


            mPidsSelfLocked.add(app);

            synchronized (mProcessMap) {
                bProcess.put(processName, app);
                mProcessMap.put(buid, bProcess);
            }
            if (!initAppProcessL(app)) {
                
                synchronized (mProcessMap) {
                    MuseProcesses.removeExact(mProcessMap, buid, app);
                }
                mPidsSelfLocked.remove(app);
                app = null;
            } else {
                app.pid = getPid(BlackBoxCore.getContext(), ProxyManifest.getProcessName(app.bpid));
                if ("com.google.android.gms".equals(packageName))
                    NotificationChecks.process(NotificationChecks.Event.gms_started,userId,app.diagnosticNumber);
            }
        }
        return app;
    }

    private int getUsingBPidL() {
        ActivityManager manager = (ActivityManager) BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
        Set<Integer> usingPs = new HashSet<>();
        for (ProcessRecord r : mPidsSelfLocked) usingPs.add(r.bpid);
        for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
            int i = parseBPid(runningAppProcess.processName);
            usingPs.add(i);
        }
        for (int i = 0; i < ProxyManifest.FREE_COUNT; i++) {
            if (usingPs.contains(i)) {
                continue;
            }
            return i;
        }
        return -1;
    }

    public void restartAppProcess(String packageName, String processName, int userId) {
        synchronized (mProcessLock) {
            int callingUid = Binder.getCallingUid();
            int callingPid = Binder.getCallingPid();
            ProcessRecord app = findProcessByPid(callingPid);;
            if (app == null) {
                String stubProcessName = getProcessName(BlackBoxCore.getContext(), callingPid);
                int bpid = parseBPid(stubProcessName);
                startProcessLocked(packageName, processName, userId, bpid, callingPid);
            }
        }
    }

    private int parseBPid(String stubProcessName) {
        String prefix;
        if (stubProcessName == null) {
            return -1;
        } else {
            prefix = BlackBoxCore.getHostPkg() + ":p";
        }
        if (stubProcessName.startsWith(prefix)) {
            try {
                return Integer.parseInt(stubProcessName.substring(prefix.length()));
            } catch (NumberFormatException e) {
                
            }
        }
        return -1;
    }

    private boolean initAppProcessL(ProcessRecord record) {
        Log.d(TAG, "initProcess: " + record.processName);
        AppConfig appConfig = record.getClientConfig();
        BProxyManagerService.get().fillAppConfigProxy(appConfig);
        Bundle bundle = new Bundle();
        bundle.putParcelable(AppConfig.KEY, appConfig);
        bundle.putInt("_ms_process_number", record.diagnosticNumber);
        Bundle init = ProviderCall.callSafely(record.getProviderAuthority(), "_Black_|_init_process_", null, bundle);
        IBinder appThread = BundleCompat.getBinder(init, "_Black_|_client_");
        if (appThread == null || !appThread.isBinderAlive()) {
            return false;
        }
        if (!attachClientL(record, appThread)) return false;

        createProc(record);
        return true;
    }

    private boolean attachClientL(final ProcessRecord app, final IBinder appThread) {
        IBActivityThread activityThread = IBActivityThread.Stub.asInterface(appThread);
        if (activityThread == null) {
            app.kill(NotificationChecks.Event.container_kill_attach);
            return false;
        }
        try {
            appThread.linkToDeath(new IBinder.DeathRecipient() {
                @Override
                public void binderDied() {
                    Log.d(TAG, "App Died: " + app.processName);
                    // Binder has already unlinked this recipient.
                    onProcessDie(app);
                }
            }, 0);
        } catch (RemoteException e) {
            return false;
        }
        app.bActivityThread = activityThread;
        try {
            app.appThread = ApplicationThreadCompat.asInterface(activityThread.getActivityThread());
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        app.initLock.open();
        return appThread.isBinderAlive();
    }

    private void onNotificationProcessExit(ProcessRecord record) {
        if (MuseProcesses.PKG.equals(record.getPackageName())) {
            NotificationChecks.record(NotificationChecks.Event.process_ended,record.userId);
            return;
        }
        BNotificationManagerService.get().deletePackageNotification(record.getPackageName(), record.userId);
    }

    public void onProcessDie(ProcessRecord record) {
        synchronized (mProcessLock) {
            // Death can arrive after a replacement has claimed a slot. Never
            // signal the old pid, or remove another profile's mapping.
            int key = BUserHandle.getUid(record.userId, record.buid);
            boolean current;
            synchronized (mProcessMap) {
                current = MuseProcesses.removeExact(mProcessMap, key, record);
            }
            boolean tracked = mPidsSelfLocked.remove(record);
            if ((current || tracked) && mPidsSelfLocked.stream().noneMatch(p -> p.bpid == record.bpid))
                removeProc(record);
            if (!current) return;
            if ("com.google.android.gms".equals(record.getPackageName()))
                NotificationChecks.process(NotificationChecks.Event.gms_ended,record.userId,record.diagnosticNumber);
            onNotificationProcessExit(record);
            if (SpaceTrace.shortcuts() && MuseProcesses.isMain(record,record.userId)) {
                Log.i("MuseAudit", "event=keep_process_died");
                try { ExitDiagnostics.ended(record); } catch (RuntimeException | LinkageError ignored) {}
            }
        }
    }

    public ProcessRecord findProcessRecord(String packageName, String processName, int userId) {
        synchronized (mProcessMap) {
            int appId = BPackageManagerService.get().getAppId(packageName);
            int buid = BUserHandle.getUid(userId, appId);
            Map<String, ProcessRecord> processRecordMap = mProcessMap.get(buid);
            if (processRecordMap == null)
                return null;
            return processRecordMap.get(processName);
        }
    }

    public void killAllByPackageName(String packageName) {
        synchronized (mProcessLock) {
            synchronized (mPidsSelfLocked) {
                List<ProcessRecord> tmp = new ArrayList<>(mPidsSelfLocked);
                int appId = BPackageManagerService.get().getAppId(packageName);
                for (ProcessRecord processRecord : mPidsSelfLocked) {
                    int appId1 = BUserHandle.getAppId(processRecord.buid);
                    if (appId == appId1 && packageName.equals(processRecord.getPackageName())) {
                        synchronized (mProcessMap) {
                            MuseProcesses.removeExact(mProcessMap,
                                    BUserHandle.getUid(processRecord.userId, appId1), processRecord);
                        }
                        tmp.remove(processRecord);
                        processRecord.kill(NotificationChecks.Event.container_kill_package);
                    }
                }
                mPidsSelfLocked.clear();
                mPidsSelfLocked.addAll(tmp);
            }
        }
    }

    public void killPackageAsUser(String packageName, int userId) {
        synchronized (mProcessLock) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process;
            synchronized (mProcessMap) {
                process = mProcessMap.remove(buid);
            }
            if (process == null) return;
            for (ProcessRecord value : process.values()) {
                value.kill(NotificationChecks.Event.container_kill_profile);
                mPidsSelfLocked.remove(value);
            }
        }
    }

    public List<ProcessRecord> getPackageProcessAsUser(String packageName, int userId) {
        synchronized (mProcessMap) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process = mProcessMap.get(buid);
            if (process == null)
                return new ArrayList<>();
            return new ArrayList<>(process.values());
        }
    }

    public int getBUidByPidOrPackageName(int pid, String packageName) {
        ProcessRecord callingProcess = findProcessByPid(pid);
        if (callingProcess == null) {
            return BPackageManagerService.get().getAppId(packageName);
        }
        return BUserHandle.getAppId(callingProcess.buid);
    }

    public int getUserIdByCallingPid(int callingPid) {
        ProcessRecord callingProcess = findProcessByPid(callingPid);
        if (callingProcess == null) {
            return 0;
        }
        return callingProcess.userId;
    }

    boolean prepareTokenProcess(ProcessRecord main, String name) {
        synchronized (mProcessLock) {
            int user = main.userId;
            String pkg = "com.google.android.gms";
            if (main.pid <= 0 || main.pid != Binder.getCallingPid() || !ownsMuse(main,user) ||
                    !DaemonService.holds(main) || !PushReceiver.providerForCaller(user)) return false;
            ProcessRecord target = startProcessLocked(pkg,name,user,-1,main.pid);
            return PushReceiver.alive(target) && target.userId == user &&
                    pkg.equals(target.getPackageName()) && name.equals(target.processName);
        }
    }

    boolean preparePushProcess(ProcessRecord sender, ProcessRecord main, String name) {
        synchronized (mProcessLock) {
            String pkg = MuseProcesses.PKG;
            int user = main.userId;
            if (sender.pid <= 0 || sender.pid != Binder.getCallingPid() || sender.userId != user ||
                    findProcessRecord(sender.getPackageName(),sender.processName,user) != sender ||
                    !PushReceiver.alive(sender) || !ownsMuse(main,user) || !DaemonService.holds(main)) return false;
            ProcessRecord target = startProcessLocked(pkg,name,user,-1,sender.pid);
            return PushReceiver.alive(target) && target.userId == user &&
                    pkg.equals(target.getPackageName()) && name.equals(target.processName);
        }
    }

    // Diagnostic daemon only. Never initialize an existing record via provider or app-thread IPC.
    MuseProcesses.Target prepareMuse(int user, String scope) {
        synchronized (mProcessLock) {
            if (!SpaceTrace.shortcuts() || !MuseProcesses.installed(user, scope)) return null;
            String pkg = MuseProcesses.PKG;
            ProcessRecord old = findProcessRecord(pkg, pkg, user);
            if (old != null) {
                return scope.equals(old.museOwner) && ownsMuse(old, user) ? new MuseProcesses.Target(old, false) : null;
            }
            int slot = MuseProcesses.vacant(user, mPidsSelfLocked, MuseProcesses.snapshot());
            if (slot < 0 || !MuseProcesses.installed(user, scope)) return null;
            Log.i("MuseAudit", "event=keep_cold_start");
            ProcessRecord fresh = startProcessLocked(pkg, pkg, user, slot, -1);
            return fresh != null && scope.equals(fresh.museOwner) && fresh.bpid == slot && ownsMuse(fresh, user)
                    ? new MuseProcesses.Target(fresh, true) : null;
        }
    }

    boolean ownsMuse(ProcessRecord record, int user) {
        synchronized (mProcessLock) {
            String pkg = MuseProcesses.PKG;
            return record != null && findProcessRecord(pkg, pkg, user) == record
                    && MuseProcesses.matches(record, user, mPidsSelfLocked, MuseProcesses.snapshot());
        }
    }

    // Do not authorize a recovery if a proxy process has been reassigned to another guest.
    boolean canRecoverMuse(int userId, int bpid) {
        synchronized (mProcessLock) {
            for (ProcessRecord p : mPidsSelfLocked) {
                boolean same = userId == p.userId && "com.facebook.aura".equals(p.getPackageName())
                        && "com.facebook.aura".equals(p.processName);
                if (same != (p.bpid == bpid)) return false;
            }
            return true;
        }
    }

    public ProcessRecord findProcessByPid(int pid) {
        synchronized (mPidsSelfLocked) {
            for (ProcessRecord processRecord : mPidsSelfLocked) {
                if (processRecord.pid == pid)
                    return processRecord;
            }
            return null;
        }
    }

    public void backfillProcessPid(int pid, String packageName, int userId) {
        if (pid <= 0 || pid == Process.myPid() || packageName == null) {
            return;
        }
        synchronized (mPidsSelfLocked) {
            for (ProcessRecord processRecord : mPidsSelfLocked) {
                if (processRecord.pid == pid) {
                    return;
                }
            }
            for (ProcessRecord processRecord : mPidsSelfLocked) {
                if (processRecord.pid <= 0
                        && processRecord.userId == userId
                        && packageName.equals(processRecord.getPackageName())) {
                    processRecord.pid = pid;
                    return;
                }
            }
        }
    }

    private static String getProcessName(Context context, int pid) {
        String processName = null;
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningAppProcessInfo info : am.getRunningAppProcesses()) {
            if (info.pid == pid) {
                processName = info.processName;
                break;
            }
        }
        if (processName == null) {
            throw new RuntimeException("processName = null");
        }
        return processName;
    }

    public static int getPid(Context context, String processName) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
            for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
                if (runningAppProcess.processName.equals(processName)) {
                    return runningAppProcess.pid;
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return -1;
    }

    private static void createProc(ProcessRecord record) {
        File cmdline = new File(BEnvironment.getProcDir(record.bpid), "cmdline");
        try {
            FileUtils.writeToFile(record.processName.getBytes(), cmdline);
        } catch (IOException ignored) {
        }
    }

    private static void removeProc(ProcessRecord record) {
        FileUtils.deleteDir(BEnvironment.getProcDir(record.bpid));
    }

    @Override
    public void systemReady() {
        FileUtils.deleteDir(BEnvironment.getProcDir());
    }
}
