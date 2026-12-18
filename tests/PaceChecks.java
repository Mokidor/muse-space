package top.niunaijun.blackboxa.view.main;

import android.os.*;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
import top.niunaijun.blackbox.DualWatch;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.*;

/** Run the same input script against either shipping ColdRun implementation.
 * Virtual time starts at guest resume. Observe the actual node call, selected
 * node read and legacy completion event independently of host telemetry. */
final class PaceChecks {
    static void run(AuraMainActivity g,int i,String test)throws Exception {
        assert i==0;
        long zero=SystemClock.now;
        long[] action={-1}, observed={-1}, change={-1};
        Handler queue=new Handler(Looper.getMainLooper());
        View v=g.window.decor;
        v.frameDelay=test.equals("noFrame")?0:test.equals("staleFrame")?300:16;
        AccessibilityNodeInfo target=item(X,false),peer=item(Y,false),active=item(X,true);
        active.selectedHook=()->{if(observed[0]<0)observed[0]=SystemClock.now-zero;};
        Runnable pair=()->TabChecks.tree(v,peer,target);
        Runnable selected=()->{change[0]=SystemClock.now-zero;TabChecks.tree(v,peer,page(),active);};
        Runnable touch=()->g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
        boolean kept=List.of("kept","drop2","drop5","manual").contains(test);
        target.actionHook=()->{
            assert action[0]<0;
            action[0]=SystemClock.now-zero;
            if(!test.equals("noEffect"))queue.postDelayed(selected,test.equals("slowEffect")?1250:200);
            if(test.equals("after5"))queue.postDelayed(pair,5000);
            if(test.equals("regress"))queue.postDelayed(pair,850);
            if(test.equals("touchAfter"))queue.postDelayed(touch,4250);
        };
        int ready=switch(test){
            case "middle" -> 1200;
            case "anchor" -> 2400;
            case "late" -> 3000;
            case "last" -> 4400;
            case "never" -> 6000;
            default -> 0;
        };
        if(ready>0)queue.postDelayed(pair,ready);
        else if(kept)selected.run();
        else pair.run();
        switch(test){
            case "drop2":queue.postDelayed(pair,2000);break;
            case "drop5":queue.postDelayed(pair,5000);break;
            case "manual":queue.postDelayed(()->{touch.run();pair.run();},3200);break;
            case "touchBefore":queue.postDelayed(touch,1200);break;
            case "earlyTouch":queue.postDelayed(touch,10);break;
            case "preCommit":queue.postDelayed(touch,980);break;
            case "lateBlur":queue.postDelayed(()->v.focus(false),5600);break;
            case "dropAtFive":queue.postDelayed(pair,5000);break;
            case "blur":queue.postDelayed(()->{v.focus(false);v.focus(true);},700);break;
            case "token":queue.postDelayed(()->v.token=new Binder(),700);break;
            case "lateFocus":v.focus=false;queue.postDelayed(()->v.focus(true),2200);break;
            case "wrong":TabChecks.tree(v,item(Y,true),page(),target);break;
            case "flicker":queue.postDelayed(selected,750);queue.postDelayed(pair,1100);break;
            case "partial":TabChecks.tree(v,target);queue.postDelayed(pair,650);break;
            case "source":target.resource=null;break;
            case "drift":queue.postDelayed(()->TabChecks.tree(v,item("unexpected",false),target),700);break;
            case "lateCommit":Messenger.deferCold=true;
                queue.postDelayed(()->Messenger.delayedCold.run(),5500);break;
        }
        DualWatch.event(g,1); DualWatch.event(g,2);
        Handler.advance(31000);
        long completed=Log.completed<0?-1:Log.completed-zero;
        boolean ok=get(slots[i],"Binding")!=null;
        String row=(Boolean.getBoolean("mt38")?"mt38":"rc120")+" "+test+" action="+action[0]+" synthetic="+change[0]+
            " observe="+observed[0]+" bound="+completed+" queries="+v.queries.size();
        System.out.println("PACE "+row);
        assert ok==(completed>=0) && !v.root.open && g.window.callback==g.window.base:row;
        assert peer.clicks==0 && target.clicks<=1 && AccessibilityNodeInfo.total==target.clicks:row;
        {
            List<String> times=Log.timeline;
            if(action[0]>=0)assert times.contains("event=action ms="+action[0]):times;
            if(ok){
                assert times.contains("event=positive ms="+observed[0]) && times.contains("event=bound ms="+completed):times;
                assert times.contains("event=final_check ms="+completed) && completed>=7100:times;
                assert action[0]<0 || completed-action[0]>=5200:times;
            }else assert !PermitChecks.store.present(host,7) && Log.events.contains("slot=A event=cold_auto_stop"):times;
            boolean good=List.of("ready","middle","anchor","late","last","kept","slowEffect","lateFocus","noFrame","staleFrame").contains(test);
            assert ok==good:row+times;
            boolean clicked=good&&!kept||List.of("after5","touchAfter","noEffect","regress","lateBlur","dropAtFive").contains(test)
                ||test.equals("touchBefore");
            assert target.clicks==(clicked?1:0):row;
            assert v.queries.size()<=21:row;
            if(test.equals("noFrame")||test.equals("staleFrame"))
                assert action[0]==1180:row;
        }
        if(List.of("ready","middle","anchor","kept","slowEffect").contains(test)){
            assert ok && completed==Math.max(7100,action[0]+5200):row;
            if(kept)assert action[0]==-1 && observed[0]==16:row;
            else {
                assert action[0]==(test.equals("anchor")?3500:test.equals("middle")?2250:1016):row;
                assert observed[0]-action[0]==(test.equals("slowEffect")?1800:220):row;
            }
        }
    }
}
