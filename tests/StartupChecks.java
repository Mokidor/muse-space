package top.niunaijun.blackboxa.view.main;

import top.niunaijun.blackbox.proxy.ProxyActivity;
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
import static top.niunaijun.blackboxa.view.main.WindowChecks.has;
import static top.niunaijun.blackboxa.view.main.GapChecks.time;

/** Absolute Fold6 mt36 timing up to probe_entry only. Everything later
 * is an explicitly simulated outcome on a fresh copy of signed state. */
final class StartupChecks {
    static void test(String test,Path scope)throws Exception {
        boolean prior=Boolean.getBoolean("mt36");
        boolean review=test.startsWith("Review");
        byte[] a=Files.readAllBytes(plan(0)),b=Files.readAllBytes(plan(1)),s=Files.readAllBytes(scope);
        Path saved=ColdChecks.path("test-orphan");
        if(review){
            byte[] pending=Files.readAllBytes(grant());
            assert pending.length==101;
            ColdPermit before=store.load(host,7);
            assert before.getInterrupted()==1 && before.hasRestart() && !before.fromThisBoot(0)&&!before.fromThisBoot(1);
            assert before.getPlans().get(0).getBoot()==android.provider.Settings.Global.count-1;
            assert before.getPlans().get(1).getBoot()==android.provider.Settings.Global.count-1;
            am.tasks.remove(cards[1]);
            ActivityManager.AppTask unknown=am.new AppTask();
            unknown.info.taskId=62;
            unknown.info.baseIntent=new Intent(host,ProxyActivity.P0.class).setFlags(0x18082000)
                .setIdentifier(Files.readString(saved));
            if(test.equals("ReviewAttached")||test.equals("ReviewEmpty")||test.equals("ReviewOther")){
                if(test.equals("ReviewEmpty")){unknown.info.numActivities=0;unknown.info.isRunning=false;}
                if(test.equals("ReviewOther"))unknown.info.baseIntent.setIdentifier("ms-dual-"+UUID.randomUUID());
                am.tasks.add(unknown);
                assert before.documents(host,null).getOutside().size()==7;
                assert before.documents(host,null).shape(1)==-1;
                assert before.documents(host,null).shape(0)==1;
                AlertDialog.accept=true;
                denied(0);denied(1);
                assert has("review_conflict")&&AlertDialog.prompts==0:Log.timeline;
            }else{
                // Independent fixture: a user has positively identified and
                // dismissed only the interrupted card. No container removal.
                assert before.documents(host,null).getOutside().size()==6;
                AlertDialog.accept=!test.equals("ReviewCancel");
                if(test.equals("ReviewCancel")){denied(1);assert AlertDialog.prompts==1 && has("review_prompt");}
            }
            assert unknown.calls==0 && unknown.removals==0 && cards[1].removals==0;
            if(!test.equals("ReviewAllow")){
                assert Arrays.equals(pending,Files.readAllBytes(grant())) && Arrays.equals(a,Files.readAllBytes(plan(0))) &&
                    Arrays.equals(b,Files.readAllBytes(plan(1))) && Arrays.equals(s,Files.readAllBytes(scope));
                assert cards[0].removals==0 && Activity.launched.isEmpty() && AccessibilityNodeInfo.total==0;
                assert pins.updates==0 && pins.requests==0;
                return;
            }
        }
        assert start(icons[1].target).finished && Activity.launched.size()==1:Log.events;
        assert AlertDialog.prompts==(review?1:0) && cards[1].removals==(review?0:1);
        assert Files.size(grant())==101 && Arrays.equals(b,Files.readAllBytes(plan(1)));
        Intent intent=Activity.launched.get(0);
        AuraMainActivity g=apps[1]=new AuraMainActivity();g.task=62;
        ActivityManager.AppTask fresh=am.new AppTask();
        fresh.info.taskId=62;fresh.info.baseIntent=intent;am.tasks.add(fresh);
        DualWatch.attach(62,BlackBoxCore.observer,intent.key,true);
        View v=g.window.decor;
        Handler queue=new Handler(Looper.getMainLooper());
        AccessibilityNodeInfo target=item(Y,false),peer=item(X,false),chosen=item(Y,true);
        Runnable selected=()->TabChecks.tree(v,peer,page(),chosen);
        TabChecks.tree(v,peer,target);
        target.actionHook=()->queue.postDelayed(selected,140);
        if(test.equals("Kept"))selected.run();
        if(test.equals("Blank")||test.equals("LateTags"))TabChecks.tree(v);
        int offset=switch(test){
            case "OldBelow" -> 5099;
            case "OldEqual" -> 5100;
            case "OldAbove" -> 5101;
            case "Slower" -> 7500;
            case "Below" -> 8499;
            case "Equal" -> 8500;
            case "Above" -> 8501;
            default -> 5251;
        };
        int frame=2574+offset;
        v.focus=false;v.frameDelay=68;
        // BEGIN enqueued before the guard timer. Occupy the UI until
        // dispatch +6609 without reordering already enqueued messages.
        SystemClock.now=2518;
        Log.resumeCost=56;
        Messenger.beginDelay=1;
        Handler.timerLag=frame-6609-180+1;
        DualWatch.event(g,1);DualWatch.event(g,2);
        assert time("resumed")==2518 && time("begin")==2574:Log.timeline;
        SystemClock.now=test.equals("Permanent")?35000:6609;
        Handler.advance(0);
        if(!test.equals("Permanent")){
            assert time("guest")==6609:Log.timeline;
            if(!test.equals("NoFocus"))queue.postDelayed(()->v.focus(true),frame-68-6609);
            if(test.equals("LateTags"))queue.postDelayed(()->TabChecks.tree(v,peer,target),frame-6609+350);
            if(test.equals("WalkExpiry"))v.scanLag=8500-offset;
            if(test.equals("SlowScan"))v.scanLag=320;
            if(test.equals("Switch"))queue.postDelayed(()->TabChecks.tree(v,target,peer),frame-6609+420);
            if(test.equals("Touch"))queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),frame-6609+640);
            if(test.equals("Focus"))queue.postDelayed(()->v.focus(false),frame-6609+610);
            if(test.equals("Lock"))queue.postDelayed(()->KeyguardManager.locked=true,frame-6609+710);
            if(test.equals("Revoke"))queue.postDelayed(()->store.clear(host,7),frame-6609+730);
            if(test.equals("Service"))queue.postDelayed(()->BlackBoxCore.binder=new Binder(),frame-6609+550);
            if(test.equals("Death"))queue.postDelayed(WindowChecks::loseManager,frame-6609+520);
            if(test.equals("LateCommit"))Messenger.commitDelay=1501;
            if(test.equals("Expired"))Messenger.readyDelay=5000;
            if(test.equals("Clock"))Messenger.alterFirst=true;
            if(test.equals("NoDone"))Messenger.loseDone=true;
            if(test.equals("StuckAfter"))queue.postDelayed(()->SystemClock.now+=20000,frame-6609+357);
        }
        Handler.advance(42000);
        String info=test+Log.timeline;
        boolean ok=prior?test.equals("OldBelow"):List.of("Exact","OldBelow","OldEqual","OldAbove","Below","Slower",
            "LateTags","SlowScan","Kept","ReviewAllow").contains(test);
        if(!test.equals("Permanent")&&!test.equals("NoFocus")){
            assert time("probe_entry")==frame:info;
            assert time("frame_queued")==frame-68:info;
        }
        if(prior && !ok || test.equals("Equal")||test.equals("Above")||test.equals("NoFocus")){
            assert v.queries.isEmpty()&&has("probe_timeout"):info;
        }
        if(prior && test.equals("Exact")){
            assert time("probe_timeout")==7825 && has("before_commit") && has("pending_review"):info;
            Files.writeString(saved,intent.key);
        }
        if(test.equals("Permanent"))assert v.queries.isEmpty():info;
        assert has("bound")==ok && has("verified")==ok:info;
        assert target.clicks==((ok&&!test.equals("Kept")||test.equals("NoDone"))?1:0) && peer.clicks==0:info;
        assert AccessibilityNodeInfo.total==target.clicks && Activity.launched.size()==1 && am.moved.isEmpty();
        assert fresh.calls==0 && fresh.removals==0 && cards[0].removals==0 && Arrays.equals(a,Files.readAllBytes(plan(0)));
        if(ok){
            assert has("positive") && has("check_one") && has("check_two") && has("final_check"):info;
            assert time("stable")-time("candidate")>=1000 && time("candidate")-time("begin")<8500;
            assert time("bound")<time("begin")+18000 && Files.size(grant())==48;
            assert store.load(host,7).getInterrupted()==-1 && store.load(host,7).fromThisBoot(1);
            assert !Arrays.equals(b,Files.readAllBytes(plan(1)));
        }else if(!test.equals("Revoke")){
            assert Files.size(grant())==101 && Arrays.equals(b,Files.readAllBytes(plan(1))) && Arrays.equals(s,Files.readAllBytes(scope));
        }
        System.out.println("STARTUP "+(prior?"mt36 ":"rc120 ")+test+" scans="+v.queries.size()+" actions="+target.clicks+
            " first="+time("candidate")+" positive="+time("positive")+" bound="+time("bound")+" "+Log.timeline);
    }
}
