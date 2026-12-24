package top.niunaijun.blackbox.core.system;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import java.util.List;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;

/** Prepare only a missing, protected secondary process of a daemon-bound guest.
 * No payload access, receiver invocation, message replay, or permission changes. */
public final class PushReceiver {
    private static final String RECEIVE = "com.google.android.c2dm.intent.RECEIVE";
    private static final String SEND = "com.google.android.c2dm.permission.SEND";
    private static final String GMS = "com.google.android.gms";
    private static final String PKG = MuseProcesses.PKG;

    public static boolean targetsMuse(Intent i) {
        if (i == null || !RECEIVE.equals(i.getAction()) || i.getSelector() != null) return false;
        if (i.getPackage() != null && !PKG.equals(i.getPackage())) return false;
        return i.getComponent() != null ? PKG.equals(i.getComponent().getPackageName()) :
                PKG.equals(i.getPackage());
    }

    static boolean eligible(ActivityInfo a) {
        return a != null && PKG.equals(a.packageName) && a.processName != null
                && a.processName.startsWith(PKG + ":") && a.processName.length() > PKG.length()+1
                && a.enabled && a.exported && SEND.equals(a.permission);
    }

    static boolean alive(ProcessRecord p) {
        return p != null && p.bActivityThread != null && p.bActivityThread.asBinder().isBinderAlive();
    }

    @SuppressWarnings("deprecation")
    private static boolean sameProvider(int user) throws PackageManager.NameNotFoundException {
        BPackageManagerService pm = BPackageManagerService.get();
        if (!pm.isInstalled(GMS,user)) return false;
        PackageInfo system = BlackBoxCore.getPackageManager().getPackageInfo(GMS,PackageManager.GET_SIGNATURES);
        return system != null && system.signatures != null && system.signatures.length == 1
                && pm.hasInstalledSigner(GMS,user,system.signatures[0]);
    }

    private static final String TOKEN = "com.google.iid.TOKEN_REQUEST";
    public static boolean providerForCaller(int user) {
        try {
            if (user < 0) return false;
            BProcessManagerService pm = BProcessManagerService.get();
            ProcessRecord main = pm.findProcessByPid(Binder.getCallingPid());
            return alive(main) && MuseProcesses.isMain(main,user) &&
                    pm.findProcessRecord(PKG,PKG,user) == main && sameProvider(user);
        } catch (Exception | LinkageError ignored) { return false; }
    }

    public static boolean tokenRequest(Intent i) {
        return i != null && TOKEN.equals(i.getAction()) && GMS.equals(i.getPackage()) &&
                i.getComponent() == null && i.getSelector() == null;
    }
    private static boolean tokenTarget(ActivityInfo a) {
        // Only a public, unprotected, package-local manifest receiver. Do
        // not infer a permission from an app id or from the container UID.
        return a != null && a.enabled && a.exported && a.permission == null &&
                GMS.equals(a.packageName) && a.processName != null &&
                (GMS.equals(a.processName) || a.processName.startsWith(GMS + ".") ||
                        a.processName.startsWith(GMS + ":"));
    }
    private static void tokenRoute(ProcessRecord main) {
        int user = main.userId;
        Event result = Event.token_route_unknown;
        try {
            List<ResolveInfo> rows = BPackageManagerService.get().queryBroadcastReceivers(
                    new Intent(TOKEN).setPackage(GMS),0,null,user);
            result = rows.isEmpty() ? Event.token_route_none :
                    rows.size() == 1 && tokenTarget(rows.get(0).activityInfo) && sameProvider(user)
                            ? Event.token_route_ready : Event.token_route_other;
        } catch (Exception | LinkageError ignored) { }
        if (DaemonService.holds(main)) NotificationChecks.process(result,user,main.diagnosticNumber);
    }
    // This is the original token request, not the topology sample. Prepare
    // one cold provider only. The ordinary broadcast path owns dispatch.
    private static void prepareToken(List<ResolveInfo> rows,int user) {
        try {
            BProcessManagerService pm = BProcessManagerService.get();
            ProcessRecord main = pm.findProcessByPid(Binder.getCallingPid());
            if (!alive(main) || !MuseProcesses.isMain(main,user) || !DaemonService.holds(main)) return;
            Event result;
            if (rows.isEmpty()) result = Event.token_no_match;
            else if (rows.size() != 1 || !tokenTarget(rows.get(0).activityInfo) ||
                    !providerForCaller(user)) result = Event.token_ineligible;
            else {
                String name = rows.get(0).activityInfo.processName;
                result = alive(pm.findProcessRecord(GMS,name,user)) ? Event.token_running :
                        pm.prepareTokenProcess(main,name) ? Event.token_prepared : Event.token_unavailable;
            }
            NotificationChecks.process(result,user,main.diagnosticNumber);
        } catch (Exception | LinkageError ignored) { NotificationChecks.record(Event.token_unavailable,user); }
    }

    // Only the original guest Binder transaction has a meaningful caller.
    public static void prepare(Intent intent, List<ResolveInfo> rows, int user) {
        if (user < 0) return;
        if (tokenRequest(intent)) { prepareToken(rows,user); return; }
        if (!targetsMuse(intent)) return;
        try {
            if (rows.isEmpty()) { NotificationChecks.record(Event.push_no_match,user); return; }
            if (rows.size()!=1 || !PKG.equals(rows.get(0).activityInfo.packageName)) return;
            ActivityInfo a = rows.get(0).activityInfo;
            NotificationChecks.record(Event.push_resolved,user);
            if (!eligible(a)) return;
            BProcessManagerService pm = BProcessManagerService.get();
            if (alive(pm.findProcessRecord(PKG,a.processName,user))) return;
            ProcessRecord sender = pm.findProcessByPid(Binder.getCallingPid());
            ProcessRecord main = pm.findProcessRecord(PKG,PKG,user);
            if (!alive(sender) || sender.userId != user || !GMS.equals(sender.getPackageName()) ||
                    !alive(main) || !MuseProcesses.isMain(main,user) ||
                    !DaemonService.holds(main) || !sameProvider(user) ||
                    !pm.preparePushProcess(sender,main,a.processName)) {
                NotificationChecks.record(Event.push_aux_failed,user);
                return;
            }
            NotificationChecks.record(Event.push_aux_ready,user);
        } catch (Exception | LinkageError ignored) {
            NotificationChecks.record(Event.push_aux_failed,user);
        }
    }

    private static boolean running(int user) {
        for (ProcessRecord p : BProcessManagerService.get().getPackageProcessAsUser(GMS,user))
            if (p.userId == user && GMS.equals(p.getPackageName()) && alive(p)) return true;
        return false;
    }

    // No guest start, bind or network operation. Sample only the original profile.
    static void sample(ProcessRecord main) {
        int user = main.userId;
        try {
            if (!DaemonService.holds(main) || !alive(main)) return;
            Event result = !BPackageManagerService.get().isInstalled(GMS,user) ? Event.gms_sample_absent :
                    running(user) ? Event.gms_sample_live : Event.gms_sample_idle;
            if (DaemonService.holds(main) && alive(main))
                NotificationChecks.process(result,user,main.diagnosticNumber);
        } catch (Exception | LinkageError ignored) {
            NotificationChecks.process(Event.gms_sample_unknown,user,main.diagnosticNumber);
        }
    }

    // A topology snapshot is not evidence of registration or receipt.
    static void inspect(ProcessRecord main) {
        int user=main.userId;
        try {
            if (!DaemonService.holds(main)) return;
            BPackageManagerService pm=BPackageManagerService.get();
            List<ResolveInfo> rows=pm.queryBroadcastReceivers(new Intent(RECEIVE).setPackage(PKG),0,null,user);
            Event route=Event.route_no_match;
            if (rows.size()>1) route=Event.route_multiple;
            if (rows.size()==1) {
                ActivityInfo a=rows.get(0).activityInfo;
                route=PKG.equals(a.processName)?Event.route_main:
                        eligible(a)?Event.route_aux:Event.route_other;
            }
            boolean installed=pm.isInstalled(GMS,user);
            boolean running=installed && running(user);
            if (!DaemonService.holds(main)) return;
            NotificationChecks.process(route,user,main.diagnosticNumber);
            NotificationChecks.process(installed?Event.gms_installed:Event.gms_absent,user,main.diagnosticNumber);
            if (installed) {
                NotificationChecks.record(running?Event.gms_live:Event.gms_not_running,user);
                tokenRoute(main);
            }
        } catch (Exception | LinkageError ignored) {
            NotificationChecks.process(Event.route_unknown,user,main.diagnosticNumber);
        }
    }
}
