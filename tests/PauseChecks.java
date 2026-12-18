package top.niunaijun.blackboxa.view.main;

import android.app.ActivityManager.AppTask;
import android.content.Context;
import android.content.ComponentName;
import android.util.Log;
import top.niunaijun.blackbox.core.system.OwnerChecks;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.List;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualPause;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.DaemonService;

import static top.niunaijun.blackbox.DualPause.*;

/** Exercises the actual daemon, relay, ledger and Kotlin trial with synthetic app tasks. */
final class PauseChecks {
    static void run(MainActivity host, DualLedger[] icons, String owner, AppTask a, AppTask b) throws Exception {
        DualTrial trial = DualTrial.INSTANCE;
        DaemonService daemon = new DaemonService();
        Method warmup = DaemonService.class.getDeclaredMethod("warmupAndBindSpace", int.class);
        warmup.setAccessible(true);
        assert call(7, owner, STATUS) == UNAVAILABLE;
        daemon.onCreate();
        try {
            assert call(7, owner, STATUS) == NOT_BOUND;
            OwnerChecks.test();
            assert BProcessManagerService.starts == 0;
            String other = DualLedger.scope(8, true).toString();
            DualLab.INSTANCE.keepAlive(host,7,RESUME,()->false);
            int messages = android.widget.Toast.errors;
            DualLab.INSTANCE.keepAlive(host,8,RESUME,()->true);
            waitFor(() -> android.widget.Toast.errors > messages);
            assert call(8,other,STATUS)==NOT_BOUND && BProcessManagerService.starts==0;
            DualLab.INSTANCE.keepAlive(host,7,RESUME,()->true);
            waitFor(() -> daemon.bound.size()==1);
            assert call(7,owner,RESUME)==PENDING && daemon.binds==1;
            assert Log.events.contains("event=keep_request_manual_missing");
            System.out.println("PASS manager RESUME action with mt9 ledger, wrong generation/selection and lost focus");
            warmup.invoke(daemon, 8);
            waitFor(() -> daemon.bound.size() == 2);
            assert daemon.bound.size() == 2;
            ServiceConnection old = daemon.bound.get(0), peer = daemon.bound.get(1);
            assert call(7, owner, PAUSE) == PENDING;
            old.onServiceConnected(component, new Binder());
            peer.onServiceConnected(component, new Binder());
            waitFor(() -> call(7,owner,STATUS)==BOUND && call(8,other,STATUS)==BOUND);
            assert call(7, owner, PAUSE) == UNSAFE;
            assert call(7, other, PAUSE) == REJECTED;
            Binder process = new Binder();
            for (int i = 0; i < 2; i++) {
                AppTask task = i == 0 ? a : b;
                task.info.numActivities = 1;
                task.info.isRunning = true;
                Intent base = task.info.baseIntent;
                task.info.topActivity = base.cmp;
                Bundle data = new Bundle();
                data.putString("key", base.key);
                data.putParcelable("proxy", base.cmp);
                data.putString("icon", icons[i].id);
                data.putString("action", Context.pins.saved.get(icons[i].id).target.action);
                data.putInt("user", 7);
                data.putInt("task", task.info.taskId);
                data.putBinder("process", process);
                data.putBinder("observer", new Binder());
                data.putBinder("instance", new Binder());
                assert BlackBoxCore.server.set(i, 7, icons[i].id, data);
            }
            assert trial.pauseReady(host, 7);
            assert !trial.pauseReady(host, 8);
            daemon.rejectUnbind = true;
            assert call(7, owner, PAUSE) == UNAVAILABLE;
            assert call(7, owner, STATUS) == BOUND;
            daemon.rejectUnbind = false;
            assert call(7, owner, PAUSE) == PAUSED;
            assert call(8, other, RESUME) == OTHER;
            assert call(7, owner, STATUS) == PAUSED;
            assert call(7, owner, CHECK) == UNSAFE;
            assert trial.inspectMode(host, 7, 0, true).getReason().equals("loss");
            assert daemon.bound.equals(List.of(peer));
            warmup.invoke(daemon, 7);
            assert BProcessManagerService.starts == 2;
            assert call(7, owner, RESUME) == PENDING;
            awaitBind(daemon, owner);
            old.onServiceDisconnected(null);
            old.onBindingDied(null);
            old.onNullBinding(null);
            assert call(7, owner, STATUS) == BOUND;
            assert call(7, owner, PAUSE) == PAUSED;
            SystemClock.now += WINDOW_MS;
            int before = daemon.binds;
            int lines = Log.events.size();
            assert call(7, owner, CHECK) == UNSAFE;
            assert call(7, owner, STATUS) == EXPIRED;
            assert daemon.binds == before && Log.events.size() == lines;
            Runnable expires = expiry(daemon);
            expires.run();
            assert call(7,owner,RESUME)==PENDING;
            awaitBind(daemon, owner);
            expires.run();
            assert daemon.binds == before + 1;
            assert BProcessManagerService.starts == 2;
            assert BProcessManagerService.target.bActivityThread.calls == 1;
            assert Log.events.contains("event=keep_existing") && Log.events.contains("event=keep_request_expiry");
            assert call(7,owner,PAUSE)==PAUSED;
            expires = expiry(daemon);
            assert call(7,owner,RESUME)==PENDING;
            expires.run();
            awaitBind(daemon,owner);
            assert daemon.binds == before + 2;
            assert call(7, owner, PAUSE) == PAUSED;
            // Stale manager-side token alone is insufficient. Both remote endpoints must die.
            process.watch.binderDied();
            assert call(7, owner, STATUS) == PAUSED;
            BProcessManagerService.target.bActivityThread.live = false;
            assert call(7, owner, STATUS) == EXITED;
            process.live = false;
            assert call(7, owner, STATUS) == EXITED;
            BProcessManagerService.free = false;
            assert call(7, owner, CHECK) == UNSAFE;
            BProcessManagerService.free = true;
            assert call(7, owner, CHECK) == EXITED;
            assert trial.inspectMode(host, 8, 0, true).getReason().equals("owner");
            assert trial.inspect(host, 7, 0).getReason().equals("boot");
            a.info.numActivities = 0;
            assert trial.inspectMode(host, 7, 0, true).getReason().equals("record");
            a.info.numActivities = 1;
            DualTrial.Check valid = trial.inspectMode(host, 7, 0, true);
            assert valid.getEntry() != null;
            a.info.taskId++;
            assert trial.submit(host, 7, 0, valid, () -> true).equals("ambiguous");
            a.info.taskId--;
            BProcessManagerService.free = false;
            assert trial.submit(host, 7, 0, valid, () -> true).equals("loss");
            BProcessManagerService.free = true;
            Context.pins.saved.get(icons[0].id).enabled = false;
            assert trial.submit(host, 7, 0, valid, () -> true).equals("pin");
            Context.pins.saved.get(icons[0].id).enabled = true;
            assert Context.am.moved.isEmpty();
            assert trial.submit(host, 7, 0, valid, () -> true).equals("returned");
            b.info.topActivity = null;
            b.info.isRunning = false;
            assert trial.submit(host, 7, 1, trial.inspectMode(host, 7, 1, true), () -> true).equals("returned");
            assert Context.am.moved.equals(List.of(63, 64));
            BProcessManagerService.forget();
            assert call(7, owner, RESUME) == PENDING;
            assert trial.submit(host, 7, 0, valid, () -> true).equals("loss");
            assert process.watch == null;
            assert a.calls == 1 && b.calls == 1;
            awaitBind(daemon, owner);
            assert daemon.bound.get(0) == peer;
            assert call(7, owner, PAUSE) == UNSAFE;
            assert BProcessManagerService.starts == 3;
            testRetries(daemon, owner, peer);
            for (AppTask task : List.of(a, b)) {
                task.calls = 0;
                task.info.numActivities = 0;
                task.info.isRunning = false;
                task.info.topActivity = null;
            }
            Context.am.moved.clear();
        } finally {
            daemon.onDestroy();
        }
        assert daemon.bound.isEmpty() && call(7, owner, STATUS) == UNAVAILABLE;
        System.out.println("PASS same boot lease, peer isolation, warmup, stale callbacks, expiry, death and A/B checks");
    }


    private static final ComponentName component = new ComponentName(Object.class);

    private static Runnable expiry(DaemonService daemon) throws Exception {
        var field = DaemonService.class.getDeclaredField("recovery");
        field.setAccessible(true);
        Object control = field.get(daemon);
        var timer = control.getClass().getDeclaredField("expiry");
        timer.setAccessible(true);
        return (Runnable)timer.get(control);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 300 && !condition.getAsBoolean(); i++) Thread.sleep(10);
        assert condition.getAsBoolean() : Log.events;
    }

    private static void awaitBind(DaemonService daemon, String owner) throws InterruptedException {
        waitFor(() -> daemon.bound.size() == 2);
        assert call(7,owner,STATUS)==PENDING;
        daemon.bound.get(1).onServiceConnected(component, new Binder());
        waitFor(() -> call(7,owner,STATUS)==BOUND);
    }

    private static void testRetries(DaemonService daemon, String owner, ServiceConnection peer) throws Exception {
        ServiceConnection first = daemon.bound.get(1);
        first.onServiceDisconnected(null);
        assert call(7,owner,STATUS)==FAILED;
        BPackageManagerService.installed=false;
        assert call(7,owner,RESUME)==UNSAFE;
        BPackageManagerService.installed=true;
        BProcessManagerService.target.museOwner="different";
        assert call(7,owner,RESUME)==PENDING;
        waitFor(() -> call(7,owner,STATUS)==FAILED);
        assert daemon.bound.equals(List.of(peer));
        BProcessManagerService.target.museOwner=owner;
        for(int mode : new int[]{1,2}){
            daemon.bindMode=mode;
            assert call(7,owner,RESUME)==PENDING;
            waitFor(() -> call(7,owner,STATUS)==FAILED);
            assert daemon.bound.equals(List.of(peer));
        }
        daemon.bindMode=0;
        for(int mode=0;mode<4;mode++){
            assert call(7,owner,RESUME)==PENDING;
            waitFor(() -> daemon.bound.size()==2);
            ServiceConnection conn=daemon.bound.get(1);
            if(mode==0)conn.onNullBinding(null);
            if(mode==1)conn.onBindingDied(null);
            if(mode==2)conn.onServiceConnected(new ComponentName(String.class),new Binder());
            if(mode==3){
                var timeout=conn.getClass().getDeclaredMethod("onTimeout");
                timeout.setAccessible(true);
                timeout.invoke(conn);
            }
            waitFor(() -> call(7,owner,STATUS)==FAILED);
            conn.onServiceConnected(component,new Binder());
            assert daemon.bound.equals(List.of(peer));
        }
        assert call(7,owner,RESUME)==PENDING;
        waitFor(() -> daemon.bound.size()==2);
        var old=daemon.bound.get(1);
        var marker=top.niunaijun.blackbox.core.env.BEnvironment.getUserDir(7).toPath().resolve(".mt3-owner");
        byte[] data=java.nio.file.Files.readAllBytes(marker);
        java.nio.file.Files.write(marker,new byte[16]);
        assert call(7,owner,RESUME)==REJECTED;
        old.onServiceConnected(component,new Binder());
        waitFor(() -> daemon.bound.size()==1);
        java.nio.file.Files.write(marker,data);
        assert call(7,owner,RESUME)==PENDING;
        waitFor(() -> daemon.bound.size()==2);
        Binder service=new Binder();
        daemon.bound.get(1).onServiceConnected(component,service);
        waitFor(() -> call(7,owner,STATUS)==BOUND);
        service.live=false;
        service.watch.binderDied();
        assert call(7,owner,STATUS)==FAILED;
        assert call(7,owner,RESUME)==PENDING;
        awaitBind(daemon,owner);
        first.onBindingDied(null);
        assert daemon.bound.get(0)==peer && call(7,owner,RESUME)==BOUND;
        assert BProcessManagerService.starts==3;
        int before = daemon.binds;
        daemon.bound.get(1).onServiceDisconnected(null);
        for(int n=0; n<700 && daemon.bound.size()!=2; n++) Thread.sleep(10);
        assert daemon.bound.size()==2;
        awaitBind(daemon,owner);
        daemon.bound.get(1).onBindingDied(null);
        Thread.sleep(5300);
        assert daemon.bound.equals(List.of(peer)) && daemon.binds==before+1;
        assert call(7,owner,STATUS)==FAILED;
        assert call(7,owner,RESUME)==PENDING;
        awaitBind(daemon,owner);
        System.out.println("PASS bounded auto retry after confirmed disconnect; explicit retry remains available");
        System.out.println("PASS NOT_BOUND retry, pending, status purity, expiry race, stale callbacks, failures, scope replacement, death");
    }
}
