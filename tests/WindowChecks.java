package top.niunaijun.blackboxa.view.main;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.util.AtomicFile;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.*;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.PermitChecks.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.*;

/** Production manager + guest, synthetic Binder, process loss, storage boundaries and clock. */
final class WindowChecks {
    static boolean has(String event) {
        return Log.timeline.stream().anyMatch(x->x.startsWith("event="+event+" "));
    }

    static void stall(String event) {
        try { Thread.sleep(2450); }catch(InterruptedException e){throw new AssertionError(e);}
        assert has(event):Log.timeline;
    }
    static void loseManager() {
        try {
            Field pending=DualLab.class.getDeclaredField("running");
            pending.setAccessible(true);pending.set(null,null);
            slots[0]=slots[1]=null;
            Binder owner=(Binder)BlackBoxCore.observer;
            owner.live=false;
            if(owner.watch!=null)owner.watch.binderDied();
        }catch(Exception e){throw new AssertionError(e);}
    }

    static void runTest(Path scope)throws Exception {
        String test=mode.substring("r26Win".length());
        if(test.startsWith("InitEmpty")){
            StartupChecks.test(test.substring("InitEmpty".length()),scope);
            return;
        }
        boolean old=Boolean.getBoolean("mt29");
        byte[] a=Files.readAllBytes(plan(0)),b=Files.readAllBytes(plan(1)),r=Files.readAllBytes(scope);
        boolean one=test.equals("traceOne"),two=test.equals("traceTwo");
        boolean publish=test.startsWith("write");
        int stop=publish?Integer.parseInt(test.substring(5,6)):0;
        linkMode=test;
        assert start(icons[1].target).finished;
        assert Activity.launched.size()==1 && cards[1].removals==1 && cards[0].removals==0;
        assert Files.size(grant())==101 && Arrays.equals(b,Files.readAllBytes(plan(1)));
        Intent intent=Activity.launched.get(0);
        if(test.equals("beforeAttach")){
            loseManager();AlertDialog.accept=false;
            denied(1);denied(0);
            assert AlertDialog.prompts==1 && Files.size(grant())==101;
            AlertDialog.accept=true;
            assert start(icons[1].target).finished;
            assert Activity.launched.size()==2 && AlertDialog.prompts==2 && AccessibilityNodeInfo.total==0;
            return;
        }
        AuraMainActivity g=apps[1]=new AuraMainActivity();g.task=62;
        ActivityManager.AppTask fresh=am.new AppTask();
        fresh.info.taskId=62;fresh.info.baseIntent=intent;am.tasks.add(fresh);
        DualWatch.attach(62,BlackBoxCore.observer,intent.key,true);
        View v=g.window.decor;
        Handler queue=new Handler(Looper.getMainLooper());
        AccessibilityNodeInfo target=item(Y,false),peer=item(X,false),chosen=item(Y,true);
        Runnable selected=()->TabChecks.tree(v,peer,page(),chosen);
        TabChecks.tree(v,peer,target);
        v.frameDelay=16;
        if(test.startsWith("Gap")){
            GapChecks.exercise(test.substring(3),g,fresh,scope,target,peer,chosen,selected,a,b,r);
            return;
        }
        if(test.startsWith("race")){
            v.focus=false;
            v.frameDelay=test.equals("raceFrame")?16:190;
            queue.postDelayed(()->v.focus(true),240);
            switch(test){
                case "raceTouch":queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),260);break;
                case "raceBlur":queue.postDelayed(()->v.focus(false),260);break;
                case "raceDetach":queue.postDelayed(()->v.attachment.onViewDetachedFromWindow(v),260);break;
                case "raceRoot":AccessibilityNodeInfo.beforeChild=()->g.root=false;break;
                case "raceTask":AccessibilityNodeInfo.beforeChild=()->g.task=88;break;
            }
        }
        if(test.startsWith("derive")){
            AsyncTask.latency=360;
            if(test.equals("deriveReject"))AsyncTask.refuse=true;
            if(test.equals("deriveFocus"))queue.postDelayed(()->v.focus(false),100);
            if(test.equals("deriveTouch"))queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),100);
            if(test.equals("deriveLoss"))queue.postDelayed(WindowChecks::loseManager,90);
            if(test.equals("deriveMissing"))queue.postDelayed(()->Store.unavailable=true,100);
            if(test.equals("deriveRevoked"))queue.postDelayed(()->store.clear(host,7),100);
        }
        if(test.startsWith("barrier")){
            Handler.hold=1054;
            if(test.equals("barrierTouch"))queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),700);
            if(test.equals("barrierFocus"))queue.postDelayed(()->v.focus(false),700);
            if(test.equals("barrierRevoke"))queue.postDelayed(()->store.clear(host,7),700);
        }
        if(one||two) {
            SystemClock.now=one?1844:1854;
            v.frameDelay=0;
            // Synthetic delivery latency to reproduce dispatched candidate and action times.
            v.focus=false;
            queue.postDelayed(()->v.focus(true),one?899:633);
            v.frameDelay=1;
            Handler.timeoutLag=one?6981:0;
            Messenger.commitDelay=one?182:433;
        }
        target.actionHook=()->{
            if(test.equals("stalledAction"))stall("action_stalled");
            if(test.equals("stalledQueue"))queue.postDelayed(()->stall("queue_stalled"),80);
            if(test.equals("stalledSample"))chosen.selectedHook=new Runnable(){
                public void run(){chosen.selectedHook=null;stall("sample_stalled");}
            };
            if(one||test.equals("blank"))TabChecks.tree(v);
            if(test.equals("tamper"))TabChecks.tree(v,item("foreign",false));
            if(test.equals("partial"))TabChecks.tree(v,target);
            if(test.equals("latePage"))TabChecks.tree(v,peer,chosen);
            if(test.equals("delayed"))queue.postDelayed(selected,1650);
            else queue.postDelayed(selected,one||List.of("blank","latePage","partial","tamper").contains(test)?380:140);
            if(test.equals("rollback"))queue.postDelayed(()->TabChecks.tree(v,peer,target),310);
            if(test.equals("disconnect"))queue.postDelayed(()->connection.onServiceDisconnected(null),300);
            if(test.equals("changed"))queue.postDelayed(()->fresh.info.taskId++,450);
            if(test.equals("revoke"))queue.postDelayed(()->store.clear(host,7),275);
            if(test.equals("switched"))queue.postDelayed(()->BlackBoxCore.binder=new Binder(),900);
            if(test.equals("lock"))queue.postDelayed(()->KeyguardManager.locked=true,250);
            if(test.equals("touch"))queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),155);
            if(test.equals("focus"))queue.postDelayed(()->v.focus(false),150);
            if(test.equals("repeat"))queue.postDelayed(()->{denied(1);denied(0);},330);
            if(test.equals("lostReply"))Messenger.loseDone=true;
            if(test.equals("late"))queue.postDelayed(()->SystemClock.now+=10700,100);
            if(two)queue.postDelayed(()->{
                // Freeze queued work then kill before the next guest callback.
                SystemClock.now=11966;loseManager();
            },180);
        };
        if(test.startsWith("death"))queue.postDelayed(WindowChecks::loseManager,Integer.parseInt(test.substring(5)));
        DualWatch.event(g,1);DualWatch.event(g,2);
        if(publish)AtomicFile.crash=stop;

        try{
            Handler.advance(32000);
            assert !publish;
        }catch(AtomicFile.Crash simulated){
            assert publish;
            loseManager();
            Handler.advance(1000);
            if(test.endsWith("Tamper"))corrupt(grant());
            if(test.endsWith("Revoke"))Files.delete(scope);
            if(test.endsWith("Peer"))corrupt(plan(0));
            denied(1);
            if(test.endsWith("Tamper")||test.endsWith("Revoke")||test.endsWith("Peer")) {
                assert Files.size(grant())>101;
                if(test.endsWith("Revoke"))assert !Files.exists(scope);
            } else {
                assert Files.size(grant())==48 && store.load(host,7).valid(host);
                assert !Arrays.equals(b,Files.readAllBytes(plan(1))) && Arrays.equals(a,Files.readAllBytes(plan(0)));
            }
            assert !has("bound") && target.clicks==1 && connects==closes;
            return;
        }
        assert connects==closes && connection==null && g.window.callback==g.window.base:Log.events;
        assert target.clicks<=1 && peer.clicks==0 && fresh.removals==0;
        assert Arrays.equals(a,Files.readAllBytes(plan(0))) && am.moved.isEmpty();
        if(test.startsWith("derive")){
            if(test.equals("deriveReject"))assert !has("key_wait");
            else assert has("key_wait");
            if(!test.equals("deriveSlow")&&!test.equals("deriveReject")){
                assert !has("bound") && !has("action_call") && target.clicks==0 && am.moved.isEmpty();
                return;
            }
        }
        if(test.startsWith("barrier")){
            assert Handler.asyncReads>=1 && has("sample_mid"):Log.timeline;
            assert !has("action_call") && !has("bound") && target.clicks==0:Log.timeline;
            if(test.equals("barrierRevoke"))assert !Files.exists(scope) && !Files.exists(grant());
            else assert !has("commit") && Arrays.equals(b,Files.readAllBytes(plan(1)));
            return;
        }
        if(test.startsWith("race")){
            boolean success=test.equals("raceFrame")||test.equals("raceTimer");
            boolean prior=Boolean.getBoolean("mt38");
            assert has("focus_timer"):Log.timeline;
            if(success){
                int expected=test.equals("raceFrame")?256:272;
                assert GapChecks.time("candidate")==expected:Log.timeline;
                assert target.clicks==1&&peer.clicks==0&&has("positive")&&has("bound"):Log.timeline;
                System.out.println("RACE "+(prior?"mt38":"rc120")+" "+test+" candidate="+expected);
            }else{
                assert !has("candidate")&&!has("action_call")&&!has("bound")&&target.clicks==0:Log.timeline;
                assert Arrays.equals(b,Files.readAllBytes(plan(1)));
            }
            return;
        }
        boolean ok=test.equals("deriveSlow")||test.equals("deriveReject")||test.startsWith("stalled")||List.of("blank","latePage","delayed","slowLink","repeat").contains(test)||one||test.equals("partial")&&!old;
        if(one||two)System.out.println("TRACE "+(old?"mt29":Boolean.getBoolean("mt38")?"mt38":"rc120")+" "+test+" "+Log.timeline);
        if(one||two)assert Log.timeline.contains("event=action ms="+(one?3926:3921)):Log.timeline;
        assert has("bound")==ok:test+Log.timeline+Log.events;
        if(ok){
            assert has("check_one") && has("check_two") && has("final_check") && has("positive");
            assert Files.size(grant())==48 && store.load(host,7).valid(host);
        }else if(test.equals("revoke"))assert !Files.exists(scope)&&!Files.exists(grant());
        else {
            assert Files.size(grant())==101 && Arrays.equals(r,Files.readAllBytes(scope));
            assert Arrays.equals(b,Files.readAllBytes(plan(1))) && !has("bound");
            if(test.equals("rollback"))assert has("rollback");
            if(test.equals("disconnect"))assert has("link_disconnected");
            if(test.equals("partial"))assert has("mark_missing");
            if(test.equals("lostReply"))assert has("done_sent")&&!has("done_received")&&has("reply_timeout");
            if(test.equals("late"))assert has("queue_late") && has("deadline");
            if(test.equals("tamper"))corrupt(grant());
            if(test.equals("wrongLink")||test.equals("silent")||test.equals("denied"))assert target.clicks==0;
            AlertDialog.accept=true;
            denied(1);denied(0);
            assert fresh.removals==0 && cards[0].removals==0 && BlackBoxCore.prepares==1;
        }
    }
}
