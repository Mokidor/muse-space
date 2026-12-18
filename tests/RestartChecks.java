package top.niunaijun.blackboxa.view.main;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.*;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.PermitChecks.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.Store;

/** Each invocation gets a new JVM, empty manager slots, and a copy of the
 * simulated launcher, app store and keystore. No Binder crosses a reboot. */
public final class RestartChecks {
    static boolean reboot(){return !mode.equals("r26Direct")&&!mode.equals("r26Enroll")&&!mode.equals("r26Dialog")&&!mode.equals("r26Before-A");}
    static boolean second(){return mode.startsWith("r26Next")||mode.startsWith("r26DirectEmptyMixed-");}
    static boolean half(){return mode.startsWith("r26NextHalf");}
    static boolean reduced(){return mode.startsWith("r26Less")||mode.startsWith("r26NextLess");}
    static boolean clean(){return mode.startsWith("r26None");}
    static boolean absent(){return mode.contains("Absent");}
    static boolean readyEvent(String e){return android.util.Log.events.contains("event="+e);}
    static void loseManager()throws Exception{
        for(int k=0;k<2;k++)if(slots[k]!=null){
            ((Binder)((Messenger)get(slots[k],"Observer")).getBinder()).responding=false;
            slots[k]=null;
        }
    }
    static void test()throws Exception{
        Path limit=ColdChecks.path("mt25-"+DualLedger.scope(7,false));
        Path scope=ColdChecks.path("mt26-"+DualLedger.scope(7,false));
        boolean direct=mode.startsWith("r26Direct") || (mode.startsWith("r26Win") && Files.notExists(limit));
        if(direct)assert Files.notExists(limit);
        byte[] oldLimit=direct?null:Files.readAllBytes(limit);
        byte[] seal=Files.readAllBytes(grant()),a=Files.readAllBytes(plan(0)),b=Files.readAllBytes(plan(1));
        List<ActivityManager.AppTask> extras=new ArrayList<>();
        ActivityManager.AppTask home=am.new AppTask();
        home.info.taskId=90;home.info.baseIntent=new Intent(host,MainActivity.class);
        am.tasks.add(home);
        for(int k=0;k<6;k++){
            ActivityManager.AppTask card=extra(100+k);
            card.info.baseIntent.key=extraKey(k);
            card.info.numActivities=0;card.info.isRunning=false;
            extras.add(card);
            if(!clean()&&(!reduced()||k<3))am.tasks.add(card);
        }
        if (Boolean.getBoolean("native.source")) {
            // A running third session must never be considered an orphan A/B
            // document, included in a restart grant or used for recovery.
            ActivityManager.AppTask session=extra(125);
            session.info.baseIntent.key="ms-space-"+UUID.randomUUID();
            session.info.baseIntent.flags &= ~Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS;
            session.info.numActivities=1;session.info.isRunning=true;
            am.tasks.add(session);
            extras.add(session);
        }
        ActivityManager.AppTask x=extras.get(0);
        if(mode.equals("r26Direct")||mode.equals("r26Enroll")||mode.equals("r26Dialog")){
            ColdPermit current=store.load(host,7);
            assert !current.hasRestart() && current.hasLimit(host)==!direct;
            ColdCards shown=current.restartProposal(host);
            if(mode.equals("r26Dialog")){
                x.info.baseIntent.key="ms-dual-"+UUID.randomUUID();
                try{current.enableRestart(host,shown);throw new AssertionError();}catch(IllegalStateException expected){}
                assert !Files.exists(scope);
            }else{
                current.enableRestart(host,shown);
                assert Files.size(scope)==44+6*97;
                ColdPermit enabled=store.load(host,7);
                assert enabled.hasRestart()&&!enabled.afterRestart();
                assert ColdCards.Companion.preview(host,7).contains("已单独授权");
            }
            assert (direct?Files.notExists(limit):Arrays.equals(oldLimit,Files.readAllBytes(limit)))&&Arrays.equals(seal,Files.readAllBytes(grant()));
            assert Activity.launched.isEmpty()&&am.moved.isEmpty()&&BlackBoxCore.prepares==0;
            return;
        }
        if(mode.startsWith("r26DirectEmptyMixed-")){
            ColdPermit p=store.load(host,7);
            assert p.hasRestart() && p.afterRestart() && p.mixedBoot() && p.getInterrupted()<0;
            assert p.getPlans().get(1).getBoot()==Settings.Global.count-1;
            assert p.getPlans().get(0).getBoot()==Settings.Global.count-2;
            assert !p.fromThisBoot(0)&&!p.fromThisBoot(1);
        }
        // Even a warm read of the relay would violate this initial condition.
        BlackBoxCore.server=null;BlackBoxCore.binder=null;BlackBoxCore.starts=BlackBoxCore.lookups=0;
        assert slots[0]==null && slots[1]==null && BlackBoxCore.observer==null;
        android.util.Log.events.clear();
        if(mode.startsWith("r26DirectEntryEmpty")){
            // The private Activity may have read a valid snapshot while it
            // was being created. It must not act on it before resume, or
            // treat it as permission after any intervening change.
            DualEntryActivity entry=new DualEntryActivity();
            entry.setIntent(SourceChecks.actual(icons[1],1));
            int reads=am.taskReads;
            entry.onCreate(null);
            java.lang.reflect.Field f=DualEntryActivity.class.getDeclaredField("read");f.setAccessible(true);
            kotlinx.coroutines.Deferred<?> job=(kotlinx.coroutines.Deferred<?>)f.get(entry);
            assert job!=null;
            for(int j=0;j<2000&&!job.isCompleted();j++)Thread.sleep(5);
            assert job.isCompleted()&&!job.isCancelled()&&job.getCompleted()!=null;
            assert Activity.launched.isEmpty()&&am.moved.isEmpty()&&am.taskReads==reads;
            assert BlackBoxCore.lookups==0&&BlackBoxCore.starts==0&&BlackBoxCore.prepares==0;
            assert Arrays.equals(seal,Files.readAllBytes(grant()));
            switch(mode.substring("r26DirectEntryEmpty".length())){
                case "Revoke":Files.delete(scope);break;
                case "Boot":Settings.Global.count++;break;
                case "Pin":(Boolean.getBoolean("native.source")?SourceChecks.original[0]:icons[0]).enabled=false;break;
                case "Removed":pins.saved.remove(SourceChecks.original[1].id);break;
                case "Query":SourceChecks.original[1].target.putExtra("target_intent_uri",SourceChecks.uri+"changed");break;
                case "User":SourceChecks.original[1].target.putExtra("userId",8);break;
                case "Peer":corrupt(plan(0));break;
                case "Lock":KeyguardManager.locked=true;break;
                case "Card":x.info.isRunning=true;break;
                case "Uninstall":BlackBoxCore.installed=false;break;
                case "Action":entry.getIntent().setAction("changed");break;
                default:throw new AssertionError(mode);
            }
            entry.onResume();
            // An unavailable installation can take all nine 1.2 s service intervals.
            // Bound the harness above that budget, without changing the app timeout.
            int polls=mode.endsWith("Uninstall")?3000:2000;
            for(int j=0;j<polls&&!entry.finished;j++)Thread.sleep(5);
            assert entry.finished&&BlackBoxCore.prepares==0&&Activity.launched.isEmpty():android.util.Log.events;
            assert am.moved.isEmpty()&&AccessibilityNodeInfo.total==0&&pins.requests==0&&pins.updates==0;
            assert Arrays.equals(seal,Files.readAllBytes(grant()));
            for(ActivityManager.AppTask card:am.tasks)assert card.removals==0;
            return;
        }
        if(mode.startsWith("r26Win")){
            WindowChecks.runTest(scope);
            for(ActivityManager.AppTask card:extras)assert card.calls==0&&card.removals==0;
            assert home.calls==0 && home.removals==0 && pins.requests==0 && pins.updates==0;
            return;
        }
        if(mode.startsWith("r26Gate")){
            run(0);run(1);
            int moves=am.moved.size(), clicks=AccessibilityNodeInfo.total, tasks=am.taskReads, reads=BlackBoxCore.lookups;
            android.util.Log.timeline.clear();
            DualEntryActivity entry=new DualEntryActivity();
            entry.setIntent(icons[1].target);entry.window.decor.focus=false;
            entry.onCreate(null);entry.onResume();
            java.lang.reflect.Field signal=DualEntryActivity.class.getDeclaredField("focusSignal");
            signal.setAccessible(true);
            for(int k=0;k<600 && signal.get(entry)==null;k++)Thread.sleep(5);
            assert signal.get(entry)!=null && WindowChecks.has("entry_focus_wait");
            assert !WindowChecks.has("hot_check") && !WindowChecks.has("service_wait");
            assert am.taskReads==tasks && BlackBoxCore.lookups==reads && am.moved.size()==moves;
            switch(mode){
                case "r26GateBinder":BlackBoxCore.binder=new Binder();break;
                case "r26GateRevoke":store.clear(host,7);break;
                case "r26GateLock":KeyguardManager.locked=true;break;
                case "r26GatePin":icons[1].enabled=false;break;
                case "r26GateConflict":x.info.isRunning=true;break;
                case "r26GateInstance":slots[0]=null;break;
                case "r26GateAction":entry.setIntent(icons[0].target);break;
            }
            entry.window.decor.focus=!mode.equals("r26GateFake");
            entry.onWindowFocusChanged(true);
            for(int k=0;k<2000&&!entry.finished;k++)Thread.sleep(5);
            boolean ok=mode.equals("r26GateValid");
            assert entry.finished && signal.get(entry)==null;
            assert WindowChecks.has("move")==ok && WindowChecks.has("hot_check")==ok:android.util.Log.timeline;
            assert am.moved.size()==moves+(ok?1:0) && clicks==AccessibilityNodeInfo.total;
            assert Activity.launched.size()==2 && BlackBoxCore.prepares==2;
            for(ActivityManager.AppTask card:extras)assert card.calls==0 && card.removals==0;
            return;
        }
        if(mode.startsWith("r26Pair")){
            run(0);run(1);
            int beforeMoves=am.moved.size(),beforeClicks=AccessibilityNodeInfo.total;
            android.util.Log.timeline.clear();
            Messenger.holdPeer=true;
            Messenger.atCheck=()->{
                // A sequential challenge cannot make the second request
                // while the first response is deliberately held.
                Runnable release=Messenger.peerPending;
                assert release!=null;
                Messenger.peerPending=null;
                release.run();
                switch(mode){
                    case "r26PairBoth":break;
                    case "r26PairService":BlackBoxCore.binder=new Binder();break;
                    case "r26PairRevoke":store.clear(host,7);break;
                    case "r26PairPin":icons[0].enabled=false;break;
                    case "r26PairExtra":x.info.isRunning=true;break;
                    case "r26PairLock":KeyguardManager.locked=true;break;
                    case "r26PairLost":Messenger.negative=true;break;
                    default:throw new AssertionError(mode);
                }
            };
            if(mode.equals("r26PairBoth")){
                hot(1,true);
                assert am.moved.size()==beforeMoves+1;
            }else{
                denied(1);
                assert am.moved.size()==beforeMoves && !WindowChecks.has("move");
            }
            assert Messenger.atCheck==null && Messenger.peerPending==null;
            assert Activity.launched.size()==2 && AccessibilityNodeInfo.total==beforeClicks;
            for(ActivityManager.AppTask card:extras)assert card.calls==0 && card.removals==0;
            return;
        }
        String reason=null;
        boolean prepare=false;
        if(mode.startsWith("r26Fast")){
            run(0);
            assert readyEvent("restart_stable") && readyEvent("restart_continuity");
            android.util.Log.events.clear();
            android.util.Log.timeline.clear();
            int target=0;
            if(mode.startsWith("r26FastRelay")){
                if(!mode.endsWith("Active"))loseManager();
                String fault=mode.substring("r26FastRelay".length());
                if(fault.length()==1){
                    BlackBoxCore.relayFault=Integer.parseInt(fault);
                    if(BlackBoxCore.relayFault<6){
                        long before=System.nanoTime();
                        hot(0,false);
                        assert (System.nanoTime()-before)/1000000>=1200;
                        assert readyEvent("restart_stable") && !readyEvent("restart_relay");
                        assert BlackBoxCore.relayReads>=2 && AccessibilityNodeInfo.total==1;
                        for(ActivityManager.AppTask card:extras)assert card.calls==0&&card.removals==0;
                        return;
                    }
                }
            }
            switch(mode){
                case "r26FastRelay6":break;
                case "r26FastNotRunning":case "r26FastWrongNumber":case "r26FastWrongProxy":case "r26FastTwoPages":
                    ActivityManager.AppTask live=am.tasks.stream().filter(z->z.info.taskId==apps[0].task)
                        .findFirst().orElseThrow();
                    Messenger.atCheck=()->{
                        if(mode.endsWith("NotRunning"))live.info.isRunning=false;
                        if(mode.endsWith("WrongNumber"))live.info.taskId=1111;
                        if(mode.endsWith("WrongProxy"))live.info.baseIntent.cmp=new ComponentName(host,ProxyActivity.P1.class);
                        if(mode.endsWith("TwoPages"))live.info.numActivities=2;
                    };
                    target=1;
                    break;
                case "r26FastRelayNegative":Messenger.negative=true;break;
                case "r26FastRelayPin":Messenger.atCheck=()->icons[1].enabled=false;break;
                case "r26FastRelayRevoke":Messenger.atCheck=()->store.clear(host,7);break;
                case "r26FastRelayService":Messenger.atCheck=()->BlackBoxCore.binder=new Binder();break;
                case "r26FastRelayCard":Messenger.atCheck=()->x.info.isRunning=true;target=1;break;
                case "r26FastRelayLock":Messenger.atCheck=()->KeyguardManager.locked=true;break;
                case "r26FastRelayActive":slots[0]=null;break;
                case "r26FastService":BlackBoxCore.binder=new Binder();break;
                case "r26FastDuring":Messenger.atCheck=()->BlackBoxCore.binder=new Binder();break;
                case "r26FastCard":Messenger.atCheck=()->x.info.isRunning=true;break;
                case "r26FastUnknown":Messenger.atCheck=()->am.tasks.add(extra(113));break;
                case "r26FastDrop":Messenger.atCheck=()->am.tasks.remove(x);break;
                case "r26FastPin":Messenger.atCheck=()->icons[1].enabled=false;break;
                case "r26FastRevoked":Messenger.atCheck=()->store.clear(host,7);break;
                case "r26FastLock":
                    Files.delete(ColdChecks.path("mt19-life-"+store.load(host,7).getPlans().get(1).getLife()));
                    break;
                case "r26FastMissing":am.tasks.remove(cards[1]);target=1;break;
                case "r26FastSwap":cards[1].info.baseIntent.key=extraKey(0);target=1;break;
                case "r26FastPeer":Messenger.atCheck=()->x.info.isRunning=true;target=1;break;
                case "r26FastPeerService":Messenger.atCheck=()->BlackBoxCore.binder=new Binder();target=1;break;
                case "r26FastNegative":Messenger.negative=true;break;
                case "r26FastPing":Messenger.atCheck=()->BlackBoxCore.binder.responding=false;break;
                case "r26FastReclaim":
                    // A stale Binder proxy can briefly report alive after guest loss.
                    java.lang.reflect.Field held=DualLife.class.getDeclaredField("held");
                    java.lang.reflect.Field key=DualLife.class.getDeclaredField("key");
                    held.setAccessible(true);key.setAccessible(true);
                    ((java.nio.channels.FileLock)held.get(null)).channel().close();
                    held.set(null,null);key.set(null,null);
                    ((Binder)((DualBinding)get(slots[0],"Binding")).instance).responding=false;
                    assert start(icons[0].target).finished;
                    assert readyEvent("restart_stable") && !readyEvent("restart_continuity");
                    assert Activity.launched.size()==2 && BlackBoxCore.prepares==2:android.util.Log.events;
                    assert android.util.Log.events.contains("slot=A event=cold_same_record");
                    break;
                default:throw new AssertionError(mode);
            }
            if(!mode.equals("r26FastReclaim")){
                denied(target);
                if(mode.startsWith("r26FastRelay")){
                    assert !readyEvent("restart_relay");
                    if(mode.endsWith("Active"))assert readyEvent("restart_stable");
                    else assert !readyEvent("restart_stable") && android.util.Log.events.contains("slot=A event=reconnect_request");
                }
                assert BlackBoxCore.prepares==1 && Activity.launched.size()==1:mode;
            }
            assert cards[1].removals==0 && AccessibilityNodeInfo.total==1;
            for(ActivityManager.AppTask card:extras)assert card.calls==0&&card.removals==0;
            return;
        }
        switch(mode){
            case "r26Repeat-A":BlackBoxCore.during=()->{denied(0);denied(1);};break;
            case "r26PostFocus":case "r26PostMark":
                run(0);
                assert Activity.launched.size()==1 && BlackBoxCore.prepares==1 && am.moved.isEmpty();
                assert AccessibilityNodeInfo.total==0 && Files.exists(scope) && store.present(host,7);
                assert Arrays.equals(a,Files.readAllBytes(plan(0))) && Arrays.equals(b,Files.readAllBytes(plan(1)));
                assert Files.size(grant())==101 && store.load(host,7).valid(host);
                assert android.util.Log.events.contains("slot=A event=cold_auto_stop");
                for(ActivityManager.AppTask card:extras)assert card.calls==0&&card.removals==0;
                return;
            case "r26Focus":reason="event=restart_block_focus";break;
            case "r26Late-A":BlackBoxCore.coldDelay=4;break;
            case "r26WaitRetry-A":BlackBoxCore.coldDelay=1;break;
            case "r26Fourth":{
                int[] calls={0};
                am.onRead=()->{if(++calls[0]==4)x.info.isRunning=true;};
                reason="event=restart_block_docs_active";break;
            }
            case "r26Join-A":{
                am.tasks.remove(x);
                int[] calls={0};
                am.onRead=()->{if(++calls[0]==3)am.tasks.add(x);};
                break;
            }
            case "r26Arrival-BA":
                am.tasks.remove(cards[1]);am.tasks.remove(x);
                int[] calls={0};
                am.onRead=()->{if(++calls[0]==2){am.tasks.add(cards[1]);am.tasks.add(x);}};
                break;
            case "r26Unarmed":reason="slot=A event=cold_block_limit_boot";break;
            case "r26Revoke":RestartGrant.Companion.revoke(host,DualLedger.scope(7,false).toString());
                reason="slot=A event=cold_block_limit_boot";break;
            case "r26Corrupt":corrupt(scope);reason="event=restart_block_seal";break;
            case "r26Short":Files.write(scope,new byte[0]);reason="event=restart_block_seal";break;
            case "r26NoKey":Store.unavailable=true;reason="event=restart_block_seal";break;
            case "r26NoPlan":corrupt(plan(1));b=Files.readAllBytes(plan(1));reason="event=restart_block_seal";break;
            case "r26NoPin":icons[1].enabled=false;reason="event=restart_block_seal";break;
            case "r26NoLock":
                Files.delete(ColdChecks.path("mt19-life-"+store.load(host,7).getPlans().get(0).getLife()));
                reason="slot=A event=cold_block_target_lock_unknown";break;
            case "r26Locked":KeyguardManager.locked=true;reason="event=entry_locked";break;
            case "r26Unlock":UserManager.unlocked=false;reason="event=entry_locked";break;
            case "r26NoService":BlackBoxCore.coldDelay=99;reason="event=restart_block_service";break;
            case "r26Running":cards[0].info.isRunning=true;reason="event=restart_block_restart_active";break;
            case "r26PeerTop":cards[1].info.topActivity=cards[1].info.baseIntent.cmp;reason="event=restart_block_restart_active";break;
            case "r26Number":x.info.taskId=41;reason="event=restart_block_docs_number";break;
            case "r26AbsentReuse":home.info.taskId=42;reason="event=restart_block_docs_number";break;
            case "r26Single":x.info.numActivities=1;reason="event=restart_block_docs_active";break;
            case "r26Active":x.info.isRunning=true;reason="event=restart_block_docs_active";break;
            case "r26Identity":cards[1].info.baseIntent.cmp=new ComponentName(host,ProxyActivity.P1.class);
                reason="event=restart_block_docs_identity";break;
            case "r26Unknown":x.info.baseIntent.key="ms-dual-"+UUID.randomUUID();reason="event=restart_block_restart_unknown";break;
            case "r26NoneReuse":home.info.taskId=103;reason="event=restart_block_restart_number";break;
            case "r26NextLessReturn":am.tasks.add(extras.get(4));reason="event=restart_block_restart_unknown";break;
            case "r26Read":x.info=null;reason="event=restart_block_docs_unreadable";break;
            case "r26Drift":
                int[] scans={0};
                am.onRead=()->{if(++scans[0]==2)am.tasks.remove(x);};
                reason="event=restart_block_transition";break;
            case "r26Switch":BlackBoxCore.during=()->BlackBoxCore.binder=new Binder();
                prepare=true;reason="slot=A event=cold_block_restart_service_changed";break;
            case "r26LateOff":BlackBoxCore.during=()->{
                try{RestartGrant.Companion.revoke(host,DualLedger.scope(7,false).toString());}
                catch(Exception e){throw new AssertionError(e);}
            };prepare=true;reason="slot=A event=cold_block_restart_revoked";break;
            case "r26LateChange":BlackBoxCore.during=()->am.tasks.remove(x);
                prepare=true;reason="slot=A event=cold_block_docs_changed";break;
            case "r26NoneCollision":BlackBoxCore.forcedKey=extraKey(4);
                prepare=true;reason="slot=A event=cold_block_restart_key";break;
            case "r26NextRollback":Settings.Global.count-=2;reason="event=restart_block_seal";break;
            case "r26Scope":Files.delete(ColdChecks.path("user-7/.mt3-owner"));DualLedger.scope(7,true);
                reason="event=restart_block_seal";break;
            default:assert mode.contains("-"):mode;
        }
        if(reason!=null){
            if(mode.equals("r26Focus")){
                DualEntryActivity entry=new DualEntryActivity();
                am.onRead=()->entry.window.decor.focus=false;
                entry.setIntent(icons[0].target);entry.onCreate(null);entry.onResume();
                for(int t=0;t<700&&!entry.finished;t++)Thread.sleep(10);
                assert entry.finished && Activity.launched.isEmpty();
            }else denied(0);
            assert android.util.Log.events.contains(reason):mode+android.util.Log.events;
            assert BlackBoxCore.prepares==(prepare?1:0) && AccessibilityNodeInfo.total==0;
            assert cards[0].removals==0 && cards[1].removals==0 && am.moved.isEmpty();
            assert Arrays.equals(a,Files.readAllBytes(plan(0)))&&Arrays.equals(b,Files.readAllBytes(plan(1))):mode;
            if(!mode.equals("r26Scope"))assert Arrays.equals(seal,Files.readAllBytes(grant()));
            if(reason.endsWith("seal")||reason.endsWith("locked"))assert BlackBoxCore.lookups==0;
        }else{
            String order=mode.substring(mode.indexOf('-')+1);
            List<String> lines=Files.readAllLines(launcher);
            for(char c:order.toCharArray()){
                int i=c-'A';
                byte[] proof=Files.readAllBytes(scope);
                if(mode.contains("Relay") && Activity.launched.size()==1)loseManager();
                long begin=System.nanoTime();
                run(i);
                if(mode.equals("r26Join-A")||mode.equals("r26WaitRetry-A")){
                    assert !WindowChecks.has("cards_complete");
                    assert (System.nanoTime()-begin)/1000000>=1990;
                }
                DualBinding binding=(DualBinding)get(slots[i],"Binding");
                assert lines.get(i*3).equals(binding.id)&&lines.get(i*3+1).equals(binding.action);
                lines.set(i*3+2,binding.key);
                assert !Arrays.equals(proof,Files.readAllBytes(scope));
                assert cards[i].removals==(absent()?0:1);
                if(reboot()){
                    String tag="slot="+c+" event=";
                    assert android.util.Log.events.contains(tag+"cold_boot_"+(absent()?"absent":mode.contains("Empty")?"empty":"record")):android.util.Log.events;
                    assert android.util.Log.events.contains(tag+"restart_renewed");
                    assert readyEvent("restart_service_ready")&&readyEvent("restart_stable");
                    assert direct?Files.notExists(limit):Arrays.equals(oldLimit,Files.readAllBytes(limit));
                }
            }
            if(mode.startsWith("r26DirectEmpty")){
                int connections=connects;
                for(char c:"BABA".toCharArray()){
                    if(mode.contains("Relay") && !mode.contains("Busy") && c=='B')loseManager();
                    hot(c-'A',true);
                }
                assert connects==connections && closes==connects;
                assert AccessibilityNodeInfo.total==2 && am.moved.size()==4 && Activity.launched.size()==2;
            }
            if(mode.equals("r26DirectHalfEmpty-B")){
                ColdPermit p=store.load(host,7);
                assert p.mixedBoot() && !p.fromThisBoot(0) && p.fromThisBoot(1);
                assert Arrays.equals(a,Files.readAllBytes(plan(0))) && cards[0].removals==0;
            }
            if(mode.startsWith("r26DirectEmptyMixed-")){
                ColdPermit p=store.load(host,7);
                assert !p.mixedBoot() && p.fromThisBoot(0) && p.fromThisBoot(1);
            }
            Files.write(launcher,lines);
            if(mode.startsWith("r26Arrival"))assert readyEvent("restart_arrival");
            assert BlackBoxCore.starts==1 && pins.requests==0 && pins.updates==0;
            assert store.load(host,7).hasRestart();
            assert ColdCards.Companion.preview(host,7).contains("已单独授权");
            if(reboot()&&order.length()==2)assert readyEvent("restart_mixed");
        }
        assert home.calls==0 && home.removals==0;
        for(ActivityManager.AppTask card:extras)assert card.calls==0&&card.removals==0;
    }
}
