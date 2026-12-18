package top.niunaijun.blackboxa.view.main;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.os.*;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.DualWatch;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.PermitChecks.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.*;
import static top.niunaijun.blackboxa.view.main.WindowChecks.has;
import static top.niunaijun.blackboxa.view.main.TabChecks.tree;

/** Same compiled host/guest paths. Frame shapes, IPC delays and schedule are injected. */
final class GapChecks {
    static long time(String event) {
        String prefix="event="+event+" ms=";
        for(String row:Log.timeline)if(row.startsWith(prefix))return Long.parseLong(row.substring(prefix.length()));
        return -1;
    }
    static void exercise(String test,AuraMainActivity g,ActivityManager.AppTask fresh,Path scope,
            AccessibilityNodeInfo target,AccessibilityNodeInfo peer,AccessibilityNodeInfo chosen,
            Runnable selected,byte[] a,byte[] b,byte[] r)throws Exception {
        boolean old=Boolean.getBoolean("mt29"),one=test.equals("foldOne"),two=test.equals("foldTwo");
        View v=g.window.decor;
        Handler queue=new Handler(Looper.getMainLooper());
        Messenger.gapMode=test;
        if(one||two){
            // Anchor at the real BEGIN. Model cold guest delivery and UI work.
            SystemClock.now=one?2059:2194;
            Messenger.beginDelay=one?600:137;
            v.frameDelay=one?77:98;
            v.scanLag=one?87:34;
            Handler.stableLag=one?368:152;
            Messenger.readyDelay=one?51:48;
            Messenger.commitDelay=one?68:27;
            Handler.earlyLag=one?16:17;
        }
        if(test.equals("slowNoGap"))Handler.earlyLag=270;
        if(test.equals("before"))tree(v,peer);
        if(test.equals("beforePartial"))queue.postDelayed(()->tree(v,page(),target),720);
        if(test.equals("keptPartial")){
            selected.run();
            queue.postDelayed(()->tree(v,chosen),1150);
        }
        if(test.equals("false"))target.mode=1;
        if(test.equals("throw"))target.mode=2;
        target.actionHook=()->{
            assert target.clicks==1;
            if(one||two){SystemClock.now+=one?12:2;v.scanLag=one?39:19;}
            AccessibilityNodeInfo single=item(Y,false);
            tree(v,single);
            switch(test){
                case "foldOne":case "partialPage":case "stuckPage":tree(v,page(),single);break;
                case "foldTwo":tree(v,peer);break;
                case "slowNoGap":tree(v,peer,target);break;
                case "idleGap":queue.postDelayed(()->tree(v,peer,target),300);break;
                case "pageOnly":case "stuck":tree(v,page());break;
                case "empty":case "stuckEmpty":tree(v);break;
                case "selected":tree(v,page(),chosen);break;
                case "unknown":tree(v,item("foreign",false));break;
                case "wrong":tree(v,item(X,true));break;
                case "disabled":single.enabled=false;break;
                case "role":single.action=false;break;
                case "source":single.resource=null;break;
                case "ambiguous":tree(v,peer,single,chosen);break;
                case "duplicate":tree(v,single,single);break;
                case "conflict":single.resource=peer.resource;break;
                case "pageSource":case "unsafePage":
                    AccessibilityNodeInfo bad=page();
                    if(test.equals("pageSource"))bad.resource=null;else bad.clickable=true;
                    tree(v,bad,single);break;
                case "pageOrder":tree(v,single,page());break;
                case "tentativeLost":tree(v,chosen);queue.postDelayed(()->tree(v,single),310);break;
                case "reorder":queue.postDelayed(()->tree(v,chosen,page(),peer),310);break;
                case "laterLost":queue.postDelayed(()->tree(v,peer,target),900);break;
                case "lateRollback":queue.postDelayed(()->tree(v,peer,target),4950);break;
                case "latePartial":queue.postDelayed(()->tree(v,chosen),4950);break;
                case "postMissing":queue.postDelayed(()->tree(v,peer),1550);break;
                case "window":queue.postDelayed(()->v.token=new Binder(),305);break;
                case "focus":queue.postDelayed(()->v.focus(false),305);break;
                case "touch":queue.postDelayed(()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent()),305);break;
                case "disconnect":queue.postDelayed(()->connection.onServiceDisconnected(null),305);break;
                case "manager":queue.postDelayed(WindowChecks::loseManager,305);break;
                case "revoked":queue.postDelayed(()->store.clear(host,7),305);break;
                case "switch":queue.postDelayed(()->BlackBoxCore.binder=new Binder(),305);break;
                case "lock":queue.postDelayed(()->KeyguardManager.locked=true,305);break;
                case "repeated":queue.postDelayed(()->{denied(1);denied(0);},305);break;
                case "lateQueue":queue.postDelayed(()->SystemClock.now+=2350,300);break;
            }
            if(!test.startsWith("stuck")&&!test.equals("reorder")){
                int delay=switch(test){
                    case "foldOne","laterLost","lateRollback","postMissing","latePartial","pageOrder" -> 370;
                    case "foldTwo" -> 1010;
                    case "slowNoGap" -> 150;
                    case "idleGap" -> 1040;
                    case "late" -> 1410;
                    case "atCheck" -> 1780;
                    case "afterCheck" -> 1860;
                    default -> 640;
                };
                queue.postDelayed(selected,delay);
            }
        };
        DualWatch.event(g,1);DualWatch.event(g,2);
        Handler.advance(32000);
        boolean pre=List.of("before","beforePartial","keptPartial").contains(test);
        boolean ok=!old&&List.of("foldOne","foldTwo","pageOnly","empty","single","selected","partialPage",
                "late","atCheck","repeated","slowAck","slowNoGap","idleGap").contains(test);
        String info=test+Log.timeline;
        if(one||two){
            System.out.println("FOLD "+(old?"mt29 ":Boolean.getBoolean("mt38")?"mt38 ":"rc120 ")+info);
            assert time("begin")== (one?2059:2194) && time("guest")== (one?2659:2331):info;
            int advance=one&&!old?308:0;
            assert has("busy_pair")==(advance>0):info;
            assert time("candidate")== (one?2823:2463) && time("stable")== (one?4191-advance:3615):info;
            assert time("commit")== (one?4242-advance:3663) && time("action_call")== (one?4310-advance:3690):info;
            assert time("action_return")== (one?4322-advance:3692) && time("early_one")== (one?4558-advance:3929):info;
            assert time(old?"mark_missing":one?"gap_page_one":"gap_plain_one")== (one?4597-advance:3948):info;
            if(old)assert !has("early_two") && !has("positive");
        }
        assert connects==closes && connection==null && g.window.callback==g.window.base && !v.root.open:info;
        assert target.clicks==(pre?0:1) && AccessibilityNodeInfo.total==target.clicks && peer.clicks==0:info;
        assert Activity.launched.size()==1 && fresh.removals==0 && am.moved.isEmpty() && cards[0].removals==0;
        assert Messenger.gapMessages<=5 && v.queries.size()<=13:info;
        assert has("bound")==ok && has("verified")==ok:info;
        assert Arrays.equals(a,Files.readAllBytes(plan(0)));
        if(ok){
            long action=time("action_return");
            if(test.equals("slowNoGap")){
                assert !has("gap_read") && !has("gap_recovered") && !has("early_two") && Messenger.gapMessages==0:info;
            }else assert has("gap_recovered") && has("positive") && Messenger.gapMessages>0:info;
            if(test.equals("idleGap"))assert Messenger.gapMessages==3 && has("early_idle"):info;
            assert time("check_one")==action+1800 && time("check_two")==action+3600:info;
            assert time("final_check")>=action+5200 && time("bound")>=time("final_check"):info;
            assert !Arrays.equals(b,Files.readAllBytes(plan(1))) && store.load(host,7).valid(host);
        }else if(test.equals("revoked")){
            assert !Files.exists(grant()) && !Files.exists(scope);
        }else{
            assert Files.size(grant())==101 && Arrays.equals(b,Files.readAllBytes(plan(1)));
            assert Arrays.equals(r,Files.readAllBytes(scope));
            if(test.startsWith("stuck")||test.equals("afterCheck")){
                assert has("gap_timeout") && !has("positive") && time("gap_timeout")==time("action_return")+1800:info;
                assert Messenger.gapMessages==5:info;
            }
            if(test.equals("wrongAck"))assert has("gap_invalid"):info;
            if(test.equals("lostAck"))assert has("gap_no_reply"):info;
            if(List.of("wrong","disabled","role","unknown","duplicate","conflict","unsafePage","source",
                "pageSource","before","beforePartial","false","throw","keptPartial").contains(test))
                assert Messenger.gapMessages==0:info;
        }
    }
}
