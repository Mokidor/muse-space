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
        var server = BNotificationManagerService.get();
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
        server.cancelNotificationWithTag(23,"A",1);
        assert nm.rows.size()==1;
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
        server=new BNotificationManagerService();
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
            if(log.startsWith("0m  app_blocked")&&log.lines().count()==16)break;
        }
        assert log.lines().count()==16 && log.lines().allMatch(line->line.matches("[01]m  (app_blocked|submitted)")):log;
        assert !log.contains("secret");
        pass("bounded and redacted local history");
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
            long limit=SystemClock.now+1000*seconds;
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

    static void connections()throws Exception {
        Fixture f=new Fixture();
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
    }
    public static void main(String[] args)throws Exception {
        try { rows();connections();coexistingChannels(); } catch(Throwable t){t.printStackTrace();System.exit(1);}
        System.exit(0);
    }
}
