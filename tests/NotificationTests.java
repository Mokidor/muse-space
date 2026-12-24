package top.niunaijun.blackbox.core.system;

import android.app.*;
import android.os.SystemClock;
import java.util.*;
import java.util.concurrent.*;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.*;
import top.niunaijun.blackbox.core.system.user.*;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;

public final class NotificationTests {
    static void pass(String label){System.out.println("PASS "+label);}
    static void rows() throws Exception {
        var clock = new Timer();
        var server = PresenceFixture.make(clock);
        var ctx = BlackBoxCore.getContext();
        var nm = ctx.manager;
        var one = new ProcessRecord(1);
        var two = new ProcessRecord(12);
        BProcessManagerService.p = one;
        // Existing v1 history must be compacted before receiving another write.
        var file=new java.io.File(ctx.getNoBackupFilesDir(),"notification-checks-v1");
        try(var out=new java.io.DataOutputStream(new java.io.FileOutputStream(file))){
            out.writeInt(16);
            for(int i=0;i<16;i++){
                out.writeLong(System.currentTimeMillis()/60000L);
                out.writeUTF(i==0?"bound":"cancelled");
            }
        }
        String old=NotificationChecks.recent(ctx);
        assert old.lines().count()==2 && old.contains("cancel_requested") && old.endsWith("bound"):old;
        pass("compact 1.3.13 cancellation history on read");
        byte[] oldLog=java.nio.file.Files.readAllBytes(file.toPath());
        try(var out=new java.io.DataOutputStream(new java.io.FileOutputStream(file))){
            out.writeInt(2);
            for(String row:new String[]{"submitted/abcdef/N91 +2300ms level4","submitted/abcdef/N92 private"}){
                out.writeLong(-System.currentTimeMillis());out.writeUTF(row);
            }
        }
        String safe=NotificationChecks.diagnostics(ctx);
        assert safe.contains("N91 +2300ms level4") && !safe.contains("private") && !safe.contains("N92"):safe;
        java.nio.file.Files.write(file.toPath(),oldLog);
        pass("unrecognized notification details rejected");
        NotificationChecks.record(NotificationChecks.Event.disconnected);
        NotificationChecks.record(NotificationChecks.Event.cancel_failed);
        for(int i=0;i<100;i++){
            server.cancelNotificationWithTag(312,"absent",1);
            server.cancelAllForCaller(1);
        }
        String history="";
        for(int i=0;i<150;i++){
            Thread.sleep(10);
            history=NotificationChecks.recent(ctx);
            if(history.lines().count()==5 && history.contains("clear_requested") && history.contains("cancel_requested"))break;
        }
        assert nm.rows.isEmpty() && history.lines().count()==5 && history.contains("disconnected") &&
            history.contains("cancel_failed") && history.endsWith("bound") && !history.contains("absent"):history;
        pass("200 cancel requests retain binding, disconnect and failure evidence");
        server.createNotificationChannel(new NotificationChannel("messages","Updates",3),1);
        server.enqueueNotificationWithTag(23,"A",new Notification(),1);
        server.enqueueNotificationWithTag(23,"B",new Notification(),1);
        server.enqueueNotificationWithTag(23,"A",new Notification(),1);
        assert nm.rows.size()==2;
        SystemClock.now+=1832;
        server.cancelNotificationWithTag(23,"A",1);
        assert nm.rows.size()==1;
        for (int i=0;i<150;i++) {
            Thread.sleep(10);
            history=NotificationChecks.recent(ctx);
            if (history.contains("cancel_after_submit")) break;
        }
        assert history.contains("received") && history.contains("submitted") &&
            history.contains("cancel_after_submit") && history.contains("cancel_requested"):history;
        pass("separate absent cancel, known submit and caller receipt");
        String details=NotificationChecks.diagnostics(ctx);
        assert details.contains("N3 +1832ms") && details.contains("N3 +0ms level3"):details;
        assert details.contains("N2 +0ms level3") && !details.contains("N2 +1832ms"):details;
        assert !details.contains("messages") && !details.contains("absent"):details;
        assert details.contains("Z  received") && details.contains("Z  submitted"):details;
        pass("timestamped per-request timings match latest submission, with channel level");
        pass("tag update and exact cancellation");
        for (String tag : new String[]{null,"","secret","SECRET"}) server.enqueueNotificationWithTag(23,tag,new Notification(),1);
        assert nm.rows.size()==5;
        for(var row:nm.rows.keySet())assert !row.getTag().contains("secret");
        pass("null, empty and case-sensitive tags remain distinct");
        BProcessManagerService.p=two;
        server.enqueueNotificationWithTag(3,"B",new Notification(),12);
        assert nm.rows.size()==6;
        server.cancelAllForCaller(1);
        server.cancelNotificationWithTag(23,"B",1);
        assert nm.rows.size()==6;
        BProcessManagerService.p=null;
        server.enqueueNotificationWithTag(23,"test",new Notification(),1);
        assert nm.rows.size()==6;
        pass("1/23 and 12/3 isolation, wrong user and unknown caller");
        BProcessManagerService.p=one;
        BProcessManagerService.get().exit();
        assert nm.rows.size()==6 && nm.channels.size()==2;
        pass("process death preserves notifications and channels");
        nm.notify(null,555,new Notification());
        server=PresenceFixture.make(clock);
        server.cancelAllForCaller(1);
        assert nm.rows.size()==2 && nm.rows.keySet().stream().anyMatch(r->r.getTag()==null);
        pass("server restart and scoped clear preserve peer and host rows");
        var ch=nm.channels.get("messages@black-1");
        ch.imp=0;
        server.enqueueNotificationWithTag(2,"X",new Notification(),1);
        assert nm.rows.size()==2 && nm.channels.size()==2 && ch.imp==0;
        var blocked = new NotificationChannelGroup("blocked", "Blocked");
        blocked.blocked = true;
        nm.createNotificationChannelGroup(blocked);
        ch.imp=4;ch.group=blocked.id;
        server.enqueueNotificationWithTag(2,"X",new Notification(),1);
        assert nm.rows.size()==2;
        ch.group=null;
        nm.enabled=false;
        server.enqueueNotificationWithTag(2,"X",new Notification(),1);
        assert nm.rows.size()==2;
        nm.enabled=true;nm.bad=true;
        server.enqueueNotificationWithTag(2,"X",new Notification(),1);
        assert nm.rows.size()==2;
        pass("blocked channel, blocked group, denied app, dispatch failure");
        nm.bad=false;
        nm.channels.remove("messages@black-1");
        server.enqueueNotificationWithTag(2,"X",new Notification(),1);
        assert nm.rows.size()==3 && nm.channels.size()==2;
        nm.noSnapshot=true;
        server.cancelAllForCaller(1);
        assert nm.rows.size()==2;
        nm.noSnapshot=false;
        server.deletePackageNotification(one.getPackageName(),12);
        assert nm.rows.size()==1;
        pass("channel re-create, snapshot unavailable, explicit cleanup");
        for(int i=0;i<100;i++)NotificationChecks.record(NotificationChecks.Event.submitted);
        NotificationChecks.record(NotificationChecks.Event.app_blocked);
        String log="";
        for(int i=0;i<150;i++) {
            Thread.sleep(10);
            log=NotificationChecks.recent(ctx);
            if(log.startsWith("0m  app_blocked\n")&&log.lines().count()==16)break;
        }
        assert log.lines().count()==16 && log.lines().allMatch(line->line.matches("[01]m  (app_blocked|submitted)")):log;
        assert !log.contains("secret");
        pass("bounded and redacted local history");
        NotificationChecks.record(NotificationChecks.Event.bound,1);
        NotificationChecks.record(NotificationChecks.Event.submitted,1);
        NotificationChecks.record(NotificationChecks.Event.bound,12);
        for(int i=0;i<150;i++) {
            Thread.sleep(10);
            log=NotificationChecks.recent(ctx);
            if(log.lines().filter(l->l.contains(" · ")).count()==3)break;
        }
        var labels=log.lines().limit(3).map(l->l.split(" · ")[1]).toList();
        assert labels.get(0).matches("[a-f0-9]{6}") && labels.get(1).equals(labels.get(2)) &&
            !labels.get(0).equals(labels.get(1)):log;
        pass("anonymous profile correlation and separation");
        var client=top.niunaijun.blackbox.fake.frameworks.BNotificationManager.get();
        int size=nm.rows.size();
        BlackBoxCore.binder=null;
        assert client.getNotificationChannel("messages")==null;
        assert client.getNotificationChannels("com.facebook.aura").isEmpty();
        assert client.getNotificationChannelGroups("com.facebook.aura").isEmpty();
        client.createNotificationChannel(new NotificationChannel("extra","X",2));
        assert !nm.channels.containsKey("extra@black-1");
        pass("missing service during channel setup does not crash");
        assert NotificationChecks.diagnostics(ctx).contains("channel_ipc_failed");
        client.enqueueNotificationWithTag(417,"private",new Notification());
        assert nm.rows.size()==size && NotificationChecks.recent(ctx).contains("ipc_failed");
        BlackBoxCore.binder=server;
        client.createNotificationChannel(new NotificationChannel("extra","X",2));
        assert nm.channels.containsKey("extra@black-1");
        assert client.getNotificationChannel("extra").getImportance()==2;
        assert client.getNotificationChannels("com.facebook.aura").stream().anyMatch(c->c.getId().equals("messages"));
        assert server.getNotificationChannels("com.facebook.aura",12).isEmpty();
        assert server.getNotificationChannels("other",1).isEmpty();
        nm.channels.get("extra@black-1").imp=0;
        assert client.getNotificationChannel("extra").getImportance()==0;
        nm.channels.get("extra@black-1").imp=4;
        assert client.getNotificationChannel("extra").getImportance()==4;
        client.deleteNotificationChannel("extra");
        assert client.getNotificationChannel("extra")==null;
        pass("reacquire before channel operations and honor changed Android channel settings");
        client.enqueueNotificationWithTag(417,"private",new Notification());
        assert nm.rows.size()==size+1;
        assert !NotificationChecks.recent(ctx).contains("private");
        assert NotificationChecks.recent(ctx).contains("Last app request (any profile)");
        pass("guest entry marker even when server is missing");
        pass("missing IPC diagnostic and one pre-send reacquisition");
        assert clock.jobs.size()==2;
        clock.advance(6);
        server.enqueueNotificationWithTag(421,"one",new Notification(),1);
        server.enqueueNotificationWithTag(421,"one",new Notification(),1);
        server.enqueueNotificationWithTag(421,"two",new Notification(),1);
        server.enqueueNotificationWithTag(421,"three",new Notification(),1);
        server.cancelNotificationWithTag(421,"three",1);
        server.enqueueNotificationWithTag(424,"late",new Notification(),1);
        server.enqueueNotificationWithTag(425,"withdrawn",new Notification(),1);
        assert clock.jobs.size()==1;
        nm.cancel(PresenceFixture.key("late"),424);
        nm.cancel(PresenceFixture.key("withdrawn"),425);
        String key=PresenceFixture.key("two");
        nm.cancel(key,421);
        nm.notify(key,422,new Notification());
        clock.advance(2);
        assert clock.jobs.size()==1;
        nm.notify(PresenceFixture.key("late"),424,new Notification());
        server.cancelNotificationWithTag(425,"withdrawn",1);
        clock.advance(4);
        assert clock.jobs.isEmpty();
        nm.noSnapshot=true;
        server.enqueueNotificationWithTag(423,"last",new Notification(),1);
        clock.advance(2);
        nm.noSnapshot=false;
        String snapshot="";
        for(int i=0;i<200;i++) {
            Thread.sleep(10);
            snapshot=NotificationChecks.diagnostics(ctx);
            if(snapshot.contains("snapshot_unavailable"))break;
        }
        var block=snapshot.split("  cancel_after_submit",3)[0];
        assert block.lines().filter(l->l.contains("  active_late · ")).count()==1 :snapshot;
        pass("late Android row confirmed once, no false negative for an intervening cancellation");
        block=snapshot.split("  cancel_after_submit",3)[0]+snapshot.split("  cancel_after_submit",3)[1];
        assert block.lines().filter(l->l.contains("  active · ")).count()==1 :snapshot;
        assert block.lines().filter(l->l.contains("  not_active · ")).count()==1 :snapshot;
        assert block.contains("  snapshot_unavailable · ") && !block.contains(key) :snapshot;
        NotificationChecks.process(NotificationChecks.Event.container_kill_profile,1,9);
        NotificationChecks.signal(1,9,9);
        NotificationChecks.signal(1,10,6);
        NotificationChecks.signal(1,11,255);
        for(int i=0;i<200;i++){
            Thread.sleep(10);
            snapshot=NotificationChecks.diagnostics(ctx);
            if(snapshot.contains("P11"))break;
        }
        assert snapshot.contains("container_kill_profile") && snapshot.contains("P9 SIGKILL(9)") &&
            snapshot.contains("P10 SIGABRT(6)") && snapshot.contains("P11") && !snapshot.contains("signal(255)"):snapshot;
        pass("host request and bounded signal names with distinct process labels");
        pass("Android active check matches tag and id, coalesces updates, skips cancels and distinguishes unavailable");
        NotificationChecks.identify("other",51);
        NotificationChecks.client(NotificationChecks.Client.app_check_off);
        NotificationChecks.identify("com.facebook.aura",52);
        NotificationChecks.delivery("secret action",true);
        NotificationChecks.delivery("com.google.android.c2dm.intent.RECEIVE",false);
        NotificationChecks.delivery("com.google.firebase.MESSAGING_EVENT",true);
        NotificationChecks.client(NotificationChecks.Client.activity_stopped);
        NotificationChecks.client(NotificationChecks.Client.app_check_on);
        NotificationChecks.client(NotificationChecks.Client.push_dynamic);
        NotificationChecks.client(NotificationChecks.Client.push_bind);
        NotificationChecks.client(NotificationChecks.Client.push_bound);
        NotificationChecks.attempted();
        NotificationChecks.ipcFailed();
        for(int i=0;i<200;i++){
            Thread.sleep(10);
            snapshot=NotificationChecks.diagnostics(ctx);
            if(snapshot.contains("P52 notify_ipc_error"))break;
        }
        assert snapshot.contains("P52 push_dynamic") && snapshot.contains("P52 push_bind") && snapshot.contains("P52 push_bound");
        assert snapshot.contains("P52 push_receiver") && snapshot.contains("P52 push_service") &&
                snapshot.contains("P52 activity_stopped") && snapshot.contains("P52 app_check_on") &&
                snapshot.contains("P52 notify_called") && snapshot.contains("P52 notify_ipc_error") &&
                !snapshot.contains("P51 ") && !snapshot.contains("secret action") &&
                !snapshot.contains("com.google.") && !NotificationChecks.recent(ctx).contains("Guest checks"):snapshot;
        pass("guest markers limited to Muse, fixed stage names and service-local process label");


    }

    // The old fork left the per-Space channel in place after creating the package-scoped
    // channel. Exercise the real service with both stored IDs and a live Android group toggle.
    static void coexistingChannels() throws Exception {
        var nm = BlackBoxCore.getContext().manager;
        nm.channels.clear();
        nm.groups.clear();
        nm.rows.clear();
        var process = new ProcessRecord(1);
        BProcessManagerService.p = process;
        var server = new BNotificationManagerService();
        String pkg = process.getPackageName();
        String currentId = "messages@black-1", scopedId = "messages@black-" + pkg + "-1";
        String currentGroupId = "current@black-group-1", scopedGroupId = "old@black-group-" + pkg + "-1";
        var currentGroup = new NotificationChannelGroup(currentGroupId, "Current");
        var scopedGroup = new NotificationChannelGroup(scopedGroupId, "Old");
        nm.createNotificationChannelGroup(currentGroup);
        nm.createNotificationChannelGroup(scopedGroup);
        var current = new NotificationChannel(currentId, "Current", 3);
        var scoped = new NotificationChannel(scopedId, "Old", NotificationManager.IMPORTANCE_NONE);
        current.setGroup(currentGroupId);
        scoped.setGroup(scopedGroupId);
        // Iterate the current channel last to catch silent overwrites of the scoped entry.
        nm.createNotificationChannel(scoped);
        nm.createNotificationChannel(current);
        current = nm.channels.get(currentId);
        scoped = nm.channels.get(scopedId);

        server.enqueueNotificationWithTag(1, "tag", new Notification(), 1);
        assert nm.rows.isEmpty() : "the enabled per-Space ID must not bypass a disabled scoped channel";
        assert nm.channels.size() == 2;
        pass("upgrade keeps package-scoped channel disabled when both IDs exist");

        assert server.ensureForegroundChannel("messages", 1).equals(scopedId);
        assert server.getNotificationChannel("messages", 1).getImportance() == NotificationManager.IMPORTANCE_NONE;
        var channels = server.getNotificationChannels(pkg, 1);
        assert channels.size() == 1 && channels.get(0).getId().equals("messages");
        assert channels.get(0).getImportance() == NotificationManager.IMPORTANCE_NONE;
        pass("foreground and channel lookup use the same persisted disabled channel");

        server.createNotificationChannel(new NotificationChannel("messages", "Default", 4), 1);
        server = new BNotificationManagerService();
        server.enqueueNotificationWithTag(2, "tag", new Notification(), 1);
        assert nm.rows.isEmpty() && nm.channels.size() == 2;
        assert nm.channels.get(currentId) == current && nm.channels.get(scopedId) == scoped;
        assert scoped.getImportance() == NotificationManager.IMPORTANCE_NONE && scopedGroupId.equals(scoped.getGroup());
        pass("registration and restart do not reset either installed channel");

        scoped.imp = 4;
        scopedGroup.blocked = true;
        server.enqueueNotificationWithTag(3, "tag", new Notification(), 1);
        assert nm.rows.isEmpty() && server.ensureForegroundChannel("messages", 1).equals(scopedId);
        scopedGroup.blocked = false;
        server.enqueueNotificationWithTag(4, "tag", new Notification(), 1);
        assert nm.rows.size() == 1 && nm.rows.values().iterator().next().getChannelId().equals(currentId);
        scopedGroup.blocked = true;
        server.enqueueNotificationWithTag(5, "tag", new Notification(), 1);
        assert nm.rows.size() == 1 && scoped.getImportance() == 4;
        pass("legacy group toggle blocks, restores, and blocks again without changing the channel");

        scopedGroup.blocked = false;
        current.imp = NotificationManager.IMPORTANCE_NONE;
        server.enqueueNotificationWithTag(6, "tag", new Notification(), 1);
        assert nm.rows.size() == 1 && server.ensureForegroundChannel("messages", 1).equals(currentId);
        current.imp = 3;
        currentGroup.blocked = true;
        server.enqueueNotificationWithTag(7, "tag", new Notification(), 1);
        assert nm.rows.size() == 1 && server.ensureForegroundChannel("messages", 1).equals(currentId);
        pass("muting the current channel or group is not undone by an enabled scoped channel");

        currentGroup.blocked = false;
        assert server.ensureForegroundChannel("messages", 1).equals(currentId);
        assert server.getNotificationChannel("messages", 1).getImportance() == 3;
        assert server.getNotificationChannels(pkg, 1).get(0).getImportance() == 3;
        nm.channels.remove(scopedId);
        nm.createNotificationChannel(new NotificationChannel("messages@black-com.example.other-1", "Peer", 0));
        nm.createNotificationChannel(new NotificationChannel("messages@black-" + pkg + "-12", "Peer Space", 0));
        server.enqueueNotificationWithTag(8, "tag", new Notification(), 1);
        assert nm.rows.size() == 2;
        assert server.ensureForegroundChannel("messages", 1).equals(currentId);
        pass("enabled channels keep the current ID and ignore other packages and Spaces");
    }

    static class Timer extends ScheduledThreadPoolExecutor {
        Timer(){super(1);}
        class Entry extends FutureTask<Void> implements ScheduledFuture<Void> {
            long due;
            Entry(Runnable r,long delay){super(r,null);due=SystemClock.now+delay;}
            public long getDelay(TimeUnit u){return u.convert(due-SystemClock.now,TimeUnit.MILLISECONDS);}
            public int compareTo(Delayed other){return Long.compare(due,((Entry)other).due);}
        }
        PriorityQueue<Entry> jobs=new PriorityQueue<>();
        @Override public ScheduledFuture<?> schedule(Runnable r,long delay,TimeUnit unit){
            Entry task=new Entry(r,unit.toMillis(delay));jobs.add(task);return task;
        }
        void advance(long seconds)throws Exception{
            advanceMillis(1000*seconds);
        }
        void advanceMillis(long millis)throws Exception{
            long limit=SystemClock.now+millis;
            int max=100;
            while(!jobs.isEmpty() && jobs.peek().due<=limit) {
                assert --max>0;
                Entry e=jobs.remove();SystemClock.now=e.due;
                if(!e.isCancelled()){e.run();if(!e.isCancelled())e.get();}
            }
            SystemClock.now=limit;
        }
    }
    static class Inline extends ScheduledThreadPoolExecutor {
        Inline(){super(1);}
        public void execute(Runnable r){r.run();}
    }
    static class Fixture {
        final Service svc=new Service();
        final Timer time=new Timer();
        final NotificationKeeper keeper=new NotificationKeeper(svc,time,new Inline());
        Fixture() {
            BUserManagerService.users.clear();
            BUserManagerService.users.add(new BUserInfo(1));
            keeper.start();keeper.start();
        }
        void end()throws Exception{
            keeper.close();int count=svc.count();time.advance(600);assert count==svc.count();time.shutdownNow();
        }
    }

    static void warmups()throws Exception {
        Fixture f=new Fixture();
        for(int i=2;i<=4;i++) BUserManagerService.users.add(new BUserInfo(i));
        f.time.advance(1);
        assert f.svc.count()==1 && BProcessManagerService.p.userId==1;
        f.keeper.start();
        for(int i=2;i<=4;i++){
            f.time.advanceMillis(599);
            assert f.svc.count()==i-1;
            f.time.advanceMillis(1);
            assert f.svc.count()==i && BProcessManagerService.p.userId==i;
        }
        f.time.advance(60);assert f.svc.count()==4;
        f.end();
        pass("four warm starts spaced 600 ms, duplicate scan cannot rebind");

        f=new Fixture();
        for(int i=2;i<=4;i++) BUserManagerService.users.add(new BUserInfo(i));
        f.time.advance(1);
        f.keeper.stop(2);
        f.time.advanceMillis(600);
        assert f.svc.count()==2 && BProcessManagerService.p.userId==3;
        f.end();
        pass("stop removes queued profile, close drops remaining warmup");

        f=new Fixture();
        for(int i=2;i<=3;i++) BUserManagerService.users.add(new BUserInfo(i));
        f.time.advance(1);
        var live=BProcessManagerService.p=new ProcessRecord(2);
        f.keeper.resumed(live);
        assert f.svc.count()==2 && f.keeper.holds(live);
        f.time.advanceMillis(599);assert f.svc.count()==2;
        f.time.advanceMillis(1);
        assert f.svc.count()==3 && BProcessManagerService.p.userId==3;
        f.time.advance(10);assert f.svc.count()==3;
        f.end();
        pass("foreground bypasses queue without a duplicate scheduled start");

        class Lag extends Inline {
            final ArrayDeque<Runnable> pending=new ArrayDeque<>();
            public void execute(Runnable r){pending.addLast(r);}
        }
        var lag=new Lag();
        var timer=new Timer();
        var service=new Service();
        var keeper=new NotificationKeeper(service,timer,lag);
        keeper.start();timer.advance(1);
        timer.advanceMillis(15599);assert lag.pending.size()==1;
        timer.advanceMillis(1);assert lag.pending.size()==2;
        lag.pending.removeFirst().run();
        lag.pending.removeLast().run(); // the successful bind also schedules PushReceiver.inspect
        timer.advance(1);assert lag.pending.size()==1 && service.count()==1;
        lag.pending.removeFirst().run();
        lag.pending.removeLast().run(); // the successful bind also schedules PushReceiver.inspect
        timer.advanceMillis(599);assert lag.pending.isEmpty();
        timer.advanceMillis(1);assert lag.pending.size()==1;
        lag.pending.removeFirst().run();
        lag.pending.removeLast().run(); // the successful bind also schedules PushReceiver.inspect
        assert service.count()==3 && BProcessManagerService.p.userId==3;
        keeper.close();timer.shutdownNow();lag.shutdownNow();
        pass("slow warmup permits next start and late completion preserves its ownership");
    }

    static void connections()throws Exception {
        Fixture f=new Fixture();
        PushReceiver.samples=0;
        f.time.advance(1);
        f.keeper.resumed(BProcessManagerService.p);
        f.time.advance(30);
        f.keeper.resumed(BProcessManagerService.p);
        f.time.advance(59);assert PushReceiver.samples==0;
        f.time.advance(1);assert PushReceiver.samples==1;
        f.time.advance(300);assert PushReceiver.samples==1;
        f.keeper.resumed(BProcessManagerService.p);
        f.time.advance(90);assert PushReceiver.samples==2;
        f.keeper.resumed(BProcessManagerService.p);
        f.keeper.stop(1);
        f.end();
        assert PushReceiver.samples==2 && f.svc.count()==1;
        pass("90s Play services sample coalesces rapid resumes, stops on detach, never rebinds");
        f=new Fixture();
        BUserManagerService.users.clear();f.time.advance(1);
        BUserManagerService.users.add(new BUserInfo(1));f.time.advance(5);
        assert f.svc.count()==1;f.end();
        pass("late user list and duplicate starts");
        f=new Fixture();
        BProcessManagerService.unavailable=true;f.time.advance(1);
        BProcessManagerService.unavailable=false;ProcessRecord.bad=true;f.time.advance(5);
        ProcessRecord.bad=false;f.time.advance(20);
        assert f.svc.count()==1;f.end();
        pass("initial process lookup and initialization failure recover");
        for(int mode:new int[]{1,2,3}) {
            f=new Fixture();f.svc.mode(mode);f.time.advance(1);
            assert f.svc.count()==1;
            if(mode==3) f.time.advance(30);
            var old=f.svc.last();f.svc.mode(0);
            f.time.advance(4);assert f.svc.count()==1;
            f.time.advance(1);assert f.svc.count()==2;
            old.onBindingDied(null);old.onNullBinding(null);
            f.time.advance(600);assert f.svc.count()==2;
            f.end();
        }
        pass("refusal, bind exception, timeout and stale callback");
        f=new Fixture();f.svc.mode(1);f.time.advance(1000);assert f.svc.count()==4;f.end();
        pass("5/20/60 retry budget exhausted");
        f=new Fixture();f.time.advance(1);
        var old=f.svc.last();old.onServiceDisconnected(null);old.onBindingDied(null);
        f.time.advance(5);assert f.svc.count()==2;
        f.svc.last().onNullBinding(null);f.time.advance(19);assert f.svc.count()==2;
        f.time.advance(1);assert f.svc.count()==3;
        f.time.advance(61);f.svc.last().onBindingDied(null);
        f.time.advance(5);assert f.svc.count()==4;f.end();
        pass("one retry per disconnect and budget reset only after stable connection");
        f=new Fixture();f.svc.mode(1);f.time.advance(1);
        BUserManagerService.users.set(0,new BUserInfo(1));f.time.advance(100);
        assert f.svc.count()==1;f.end();
        f=new Fixture();f.svc.mode(1);f.time.advance(1);
        BPackageManagerService.available=false;f.time.advance(100);
        assert f.svc.count()==1;f.end();BPackageManagerService.available=true;
        pass("no retry for recycled profile or removed application");
        f=new Fixture();f.svc.mode(1);f.time.advance(1);f.keeper.stop(1);
        f.time.advance(150);assert f.svc.count()==1;f.end();
        f=new Fixture();f.svc.mode(3);f.time.advance(1);f.end();
        pass("explicit stop and service shutdown cancel future retries");
        f=new Fixture();f.svc.mode(1);f.time.advance(120);
        assert f.svc.count()==4;
        var stale=BProcessManagerService.p;
        var live=BProcessManagerService.p=new ProcessRecord(1);
        f.svc.mode(0);f.keeper.resumed(stale);assert f.svc.count()==4;
        f.keeper.resumed(live);f.keeper.resumed(live);f.time.advance(300);
        assert f.svc.count()==5 && BProcessManagerService.p==live;
        assert f.keeper.holds(live) && !f.keeper.holds(stale);
        var other=BProcessManagerService.p=new ProcessRecord(1);
        f.keeper.resumed(other);assert f.svc.count()==6;
        f.keeper.stop(1);f.keeper.resumed(other);f.time.advance(300);
        assert !f.keeper.holds(live) && !f.keeper.holds(other);
        assert f.svc.count()==6;
        f.end();f.keeper.resumed(other);assert f.svc.count()==6;
        pass("real resume restores exhausted or replaced binding once, stop respected");
        f=new Fixture();f.time.advance(1);
        BUserManagerService.users.add(new BUserInfo(12));
        live=BProcessManagerService.p=new ProcessRecord(12);
        f.keeper.resumed(live);f.keeper.resumed(live);
        assert f.svc.count()==2 && BProcessManagerService.p==live;
        f.end();
        pass("late second profile resumes without restarting either guest");
        f=new Fixture(); f.time.advance(1);
        var endpoint=BProcessManagerService.p.asBinder();
        var lost=endpoint.watch;
        var gone=f.svc.last();
        assert lost!=null;
        endpoint.live=false;
        lost.binderDied(); lost.binderDied();
        assert endpoint.watch==null;
        f.time.advance(4); assert f.svc.count()==1;
        f.time.advance(1); assert f.svc.count()==2;
        var replacement=BProcessManagerService.p.asBinder();
        assert replacement!=endpoint && replacement.watch!=null;
        gone.onServiceDisconnected(null); lost.binderDied(); f.time.advance(120);
        assert f.svc.count()==2 && replacement.watch!=null;
        var late=replacement.watch;
        f.keeper.stop(1); replacement.live=false; late.binderDied();
        f.time.advance(300); assert f.svc.count()==2 && replacement.watch==null;
        f.end();
        pass("missing disconnect, exactly one retry, old death and stopped profile fenced");
        var queue=new ArrayDeque<Runnable>();
        var dead=new android.os.Binder(); dead.live=false;
        int[] deaths={0};
        var before=top.niunaijun.blackbox.GuestWatch.start(dead,queue::add,()->deaths[0]++);
        assert queue.size()==1; before.close(); queue.remove().run(); assert deaths[0]==0;
        var after=top.niunaijun.blackbox.GuestWatch.start(dead,queue::add,()->deaths[0]++);
        after.binderDied(); assert queue.size()==1; queue.remove().run();
        after.close(); assert deaths[0]==1;
        pass("binder already dead, cancellation before delivery, duplicate callback");
        f=new Fixture();f.time.advance(1);
        var disconnected=f.svc.last();
        disconnected.onServiceDisconnected(null);
        var foreground=BProcessManagerService.p=new ProcessRecord(1);
        f.keeper.resumed(foreground);
        assert f.svc.count()==2 && BProcessManagerService.p==foreground;
        disconnected.onBindingDied(null);f.time.advance(6);
        assert f.svc.count()==2 && BProcessManagerService.p==foreground;
        f.svc.last().onServiceDisconnected(null);
        f.time.advance(19);assert f.svc.count()==2;
        f.time.advance(1);assert f.svc.count()==3;
        f.end();
        pass("verified foreground resume replaces queued retry once without resetting failure budget");
    }
    public static void main(String[] args)throws Exception {
        try { rows();connections();warmups();coexistingChannels(); } catch(Throwable t){t.printStackTrace();System.exit(1);}
        System.exit(0);
    }
}
