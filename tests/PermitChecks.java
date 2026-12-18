package top.niunaijun.blackboxa.view.main;

import android.app.*;
import android.content.*;
import android.content.pm.ShortcutInfo;
import android.os.*;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.*;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.*;

/** Fresh JVM per case. Only the simulated system launcher, persisted cards, app files
 * and deterministic test keystore survive the seed JVM. No old Slot or Binder. */
public final class PermitChecks {
    static final DualLab lab=DualLab.INSTANCE;
    static final ColdPermit.Companion store=ColdPermit.Companion;
    static final ShortcutInfo[] icons=new ShortcutInfo[2];
    static final ActivityManager.AppTask[] cards=new ActivityManager.AppTask[2];
    static final AuraMainActivity[] apps=new AuraMainActivity[2];
    static final Path launcher=ColdChecks.path("test-system");
    static String mode;
    static Path grant()throws Exception {return ColdChecks.path("mt23-"+DualLedger.scope(7,false));}
    static Path plan(int i){return ColdChecks.path("mt19-"+"AB".charAt(i));}
    static void corrupt(Path p)throws Exception{
        byte[] bytes=Files.readAllBytes(p);bytes[bytes.length-1]^=4;Files.write(p,bytes);
    }
    static void seed()throws Exception {
        Pair a=new Pair(0,41),b=new Pair(1,42);
        ColdChecks.card(a);ColdChecks.card(b);
        icons[0]=a.pin();icons[1]=b.pin();
        if(Boolean.getBoolean("native.source")) {
            SourceChecks.convert(a,!Boolean.getBoolean("native.alias"));
            SourceChecks.convert(b,true);
        }
        provision(a,b);am.moved.clear();
        AlertDialog.accept=true;
        lab.authorizeDirect(host,7,()->true);
        assert lab.directEnabled(7) && !store.present(host,7);
        AlertDialog.accept=false;
        lab.authorizePersistent(host,7,()->true);
        assert !store.present(host,7);
        AlertDialog.accept=true;
        lab.authorizePersistent(host,7,()->true);
        assert !lab.directEnabled(7) && store.present(host,7):android.util.Log.events;
        assert Files.size(grant())==48 && store.load(host,7).valid(host);
        Files.write(launcher,List.of(icons[0].id,icons[0].target.action,a.binding.key,
            icons[1].id,icons[1].target.action,b.binding.key));
        if(mode.equals("hotOnly")){
            apps[0]=a.guest;apps[1]=b.guest;
            List<ActivityManager.AppTask> extras=new ArrayList<>();
            for(int k=0;k<6;k++){
                ActivityManager.AppTask other=extra(100+k);
                other.info.numActivities=0;other.info.isRunning=false;
                extras.add(other);am.tasks.add(other);
            }
            ColdPermit current=store.load(host,7);
            current.enableRestart(host,current.restartProposal(host));
            Path scope=ColdChecks.path("mt26-"+DualLedger.scope(7,false));
            List<Path> files=List.of(plan(0),plan(1),grant(),scope);
            List<byte[]> original=new ArrayList<>();
            for(Path file:files)original.add(Files.readAllBytes(file));
            int before=connects,clicks=AccessibilityNodeInfo.total;
            for(char c:"BABA".toCharArray()){
                android.util.Log.timeline.clear();
                hot(c-'A',true);
            }
            assert connects==before && clicks==AccessibilityNodeInfo.total && Activity.launched.isEmpty();
            for(int k=0;k<files.size();k++)assert Arrays.equals(original.get(k),Files.readAllBytes(files.get(k)));
            for(ActivityManager.AppTask other:extras)assert other.calls==0 && other.removals==0;
        }
        if(mode.equals("manager")){
            for(Pair p:List.of(a,b)){
                ((Binder)((Messenger)get(p.s,"Observer")).getBinder()).responding=false;
                slots[p.index]=null;
            }
            for(Pair p:List.of(b,a)){
                assert start(icons[p.index].target).finished;
                assert am.moved.get(am.moved.size()-1)==p.state.task;
                DualWatch.event(p.guest,2);DualWatch.event(p.guest,3);
            }
            assert Activity.launched.isEmpty() && BlackBoxCore.prepares==0;
        }
        if(mode.equals("guest")){
            DirectChecks.old=new Pair[]{a,b};
            DirectChecks.icon=icons;
            DirectChecks.prompts=AlertDialog.prompts;
            DirectChecks.exitGuest();
            DirectChecks.launch(1,"durable");
            DirectChecks.launch(0,"durable");
            assert store.load(host,7).valid(host);
        }
    }
    static void restore()throws Exception {
        setup();
        List<String> lines=Files.readAllLines(launcher);
        boolean mt26=mode.startsWith("r26");
        boolean boot=mode.startsWith("boot")||(mt26&&RestartChecks.reboot());
        boolean again=mode.contains("Again-");
        if(boot)Settings.Global.count+=again||RestartChecks.second()?2:1;
        assert slots[0]==null && slots[1]==null && !lab.directEnabled(7);
        for(int i=0;i<2;i++){
            ShortcutInfo pin=icons[i]=new ShortcutInfo();
            pin.id=lines.get(i*3);
            pin.target=new Intent(host,DualEntryActivity.class).setAction(lines.get(i*3+1));
            if(Boolean.getBoolean("native.source")){
                ShortcutInfo real=SourceChecks.publish(i);
                if (!DualLedger.read(host,i).primary) pins.saved.put(pin.id,pin);
                assert DualLedger.read(host,i).source.equals(real.target.action);
                assert DualLedger.read(host,i).bound.equals(pin.target.action);
            } else pins.saved.put(pin.id,pin);
            ActivityManager.AppTask card=cards[i]=am.new AppTask();
            card.info.taskId=(again||(mode.equals("limitSplit")&&i==0)?61:41)+i;
            if(RestartChecks.second()&&(!RestartChecks.half()||i==0))card.info.taskId=61+i;
            if(mode.startsWith("r26DirectEmptyMixed-"))card.info.taskId=(i==0?41:62);
            card.info.baseIntent=new Intent(host,ProxyActivity.P0.class)
                .setFlags(0x18082000).setIdentifier(lines.get(i*3+2));
            if(boot&&!mode.equals("bootRunning"))card.info.isRunning=false;
            if(mode.contains("Empty")){card.info.isRunning=false;card.info.numActivities=0;}
            if(!mode.contains("Absent"))am.tasks.add(card);
        }
        if(mt26)return;
        assert store.load(host,7).valid(host);
        assert store.load(host,7).state(host,0)==DualLife.State.RELEASED;
    }
    static void denied(int i){
        int n=Activity.launched.size(),m=am.moved.size();
        assert start(SourceChecks.actual(icons[i],i)).finished;
        assert n==Activity.launched.size() && m==am.moved.size():mode+android.util.Log.events;
    }
    static void run(int i)throws Exception{
        int j=1-i,n=Activity.launched.size(),before=AccessibilityNodeInfo.total;
        byte[] sibling=Files.readAllBytes(plan(j)),permit=Files.readAllBytes(grant());
        boolean peerPresent=am.tasks.contains(cards[j]);
        int prompts=AlertDialog.prompts;
        if(mode.equals("repeat"))BlackBoxCore.during=()->{denied(i);denied(j);};
        boolean timed=mode.startsWith("r26DirectEmpty")||mode.equals("r26DirectHalfEmpty-B");
        boolean gap=mode.startsWith("r26DirectEmptyGap-");
        boolean relay=mode.startsWith("r26DirectEmptyRelay")||mode.equals("r26DirectHalfEmpty-B");
        boolean control=mode.contains("RelayControl"), full=mode.contains("RelayFull");
        boolean busy=mode.contains("RelayBusy");
        boolean fold37=mode.contains("RelayFold37");
        int tasks=am.taskReads,pinCount=pins.pinReads;
        boolean old=Boolean.getBoolean("mt38") || Boolean.getBoolean("mt37");
        boolean overlap=mode.equals("r26DirectOverlapEmpty-B");
        if(overlap){BlackBoxCore.serviceDelay=650;SystemClock.beginHost();}
        long sent=System.nanoTime();
        assert start(SourceChecks.actual(icons[i],i)).finished;
        if(overlap){
            SystemClock.endHost();
            long first=GapChecks.time("cards_first"),ready=GapChecks.time("service_ready"),stable=GapChecks.time("cards_stable");
            assert first>=0 && ready>=650 && stable-first>=295 && BlackBoxCore.serviceDone:android.util.Log.timeline;
            assert first<ready && (WindowChecks.has("overlap_pair")||WindowChecks.has("overlap_first")):android.util.Log.timeline;
            System.out.println("OVERLAP "+(old?"mt38":"rc120")+" first="+first+" ready="+ready+" stable="+stable+" pair="+WindowChecks.has("overlap_pair"));
        }
        long launched=(System.nanoTime()-sent)/1000000;
        if(timed)System.out.println("READS "+(old?"mt38":"rc120")+" "+mode+" "+"AB".charAt(i)+" tasks="+
            (am.taskReads-tasks)+" pins="+(pins.pinReads-pinCount));
        if(timed && Boolean.getBoolean("native.source")) {
            assert WindowChecks.has("entry_read"):android.util.Log.timeline;
        }
        BlackBoxCore.during=null;
        assert Activity.launched.size()==n+1 && BlackBoxCore.prepares==n+1:mode+android.util.Log.events;
        assert prompts==AlertDialog.prompts && get(slots[i],"Binding")==null;
        assert !am.tasks.contains(cards[i]) && am.tasks.contains(cards[j])==peerPresent;
        boolean fenced=mode.startsWith("r26") && RestartChecks.reboot();
        assert Files.exists(plan(i))==fenced && Arrays.equals(sibling,Files.readAllBytes(plan(j)));
        if(fenced)assert Files.size(grant())==101;
        Intent intent=Activity.launched.get(n);
        assert intent.watch==1;
        if(mode.equals("interrupted")){
            slots[0]=slots[1]=null;
            Field pending=DualLab.class.getDeclaredField("running");pending.setAccessible(true);pending.set(null,null);
            denied(i);denied(j);assert BlackBoxCore.prepares==1;
            return;
        }
        if(mode.equals("repeat")){denied(i);denied(j);}
        AuraMainActivity g=apps[i]=new AuraMainActivity();g.task=(mode.contains("Again-")||RestartChecks.second()?81:61)+i;
        ActivityManager.AppTask t=am.new AppTask();
        t.info.taskId=g.task;t.info.baseIntent=intent;am.tasks.add(t);
        DualWatch.attach(g.task,BlackBoxCore.observer,intent.key,true);
        View v=g.window.decor;
        if(mode.startsWith("pace")){PaceChecks.run(g,i,mode.substring(4));return;}
        if(timed) v.frameDelay=16;
        boolean kept=mode.equals("kept");
        AccessibilityNodeInfo target=item(i==0?X:Y,kept),peer=item(i==0?Y:X,false);
        if(kept)TabChecks.tree(v,peer,page(),target);
        else TabChecks.tree(v,peer,target);
        if(timed) target.actionHook=()->{
            if(gap) {
                if(i==0)TabChecks.tree(v,peer);
                else TabChecks.tree(v,page(),target);
            }
            new Handler(Looper.getMainLooper()).postDelayed(
                ()->TabChecks.tree(v,peer,page(),item(i==0?X:Y,true)),gap?980:200);
        };
        // Previous full process cold trace is separate from the newer
        // task-cold Fold6 replay. No startup gains injected before BEGIN.
        if(fold37) {
            // Reuse measured dispatch->resumed, BEGIN, focus and scan costs.
            // No assumed improvement to process startup. Simulated UI readiness
            // falls between the two post-action reads; never infer it from logs.
            boolean first=n==0;
            Handler.asyncReads=0;
            android.util.Log.resumeCost=first?36:110;
            SystemClock.now+=first?2959:1064;
            Messenger.beginDelay=first?1134:271;
            v.focus=false;
            v.frameDelay=first?27:80;
            // On A the original 180 ms timer was already overdue at vsync.
            Handler.timerLag=first?0:8;
            Handler queue=new Handler(Looper.getMainLooper());
            queue.postDelayed(()->v.focus(true),first?1236:488);
            v.costs=first?new int[]{0,68,136,71,135,137,47,84,138,46,65}
                         :new int[]{0,40,41,36,34,37,35,47,71,77,76};
            Messenger.readyDelay=first?4:2;
            Messenger.commitDelay=first?66:54;
            Handler.earlyLag=first?30:42;
            Handler.secondDue=103;
            Handler.secondCost=first?38:51;
            Handler.foldLag=first?2:1;
            target.actionHook=()->{
                SystemClock.now+=first?6:4;
                TabChecks.tree(v,page());
                queue.postDelayed(()->TabChecks.tree(v,peer,page(),item(i==0?X:Y,true)),360);
            };
        }else if(busy){
            // Fold6 mt35: task cold, second launch reconnects. Replay from
            // dispatch, no inferred IPC savings. The first timer loses to
            // the frame. Simulate the busy UI separately from scan costs.
            boolean first=n==0;
            Handler.replayBase=SystemClock.now;
            SystemClock.now+=first?1301:994;
            Messenger.beginDelay=first?1256:282;
            v.frameDelay=first?418:179;
            Handler.asyncReads=Handler.nextRead=0;
            Handler.fixedBusy=first&&mode.contains("Fixed");
            Handler.traffic=first?new int[]{240,273,402,407,447,4,7,4,24}:
                                  new int[]{0,1,2,1,42,94,11,1,4,33};
            v.scanLag=first?220:45;
            v.costs=first?new int[]{0,0,157,265,180,0,95,58,40,50,60}:
                          new int[]{0,0,43,76,66,0,96,101,77,104,75};
            Messenger.readyDelay=first?94:64;
            Messenger.commitDelay=first?166:42;
            Messenger.slowFirstAck=!first;
            target.actionHook=()->{
                SystemClock.now+=first?9:5;
                TabChecks.tree(v,page());
                new Handler(Looper.getMainLooper()).postDelayed(
                    ()->TabChecks.tree(v,peer,page(),item(i==0?X:Y,true)),first?880:620);
            };
        }else if(relay && full){
            boolean first=n==0;
            SystemClock.now+=first?3434:1255;
            Messenger.beginDelay=first?1072:411;
            Messenger.barrier=0;Handler.fold=false;Handler.fixedBusy=false;
            v.frameDelay=first?541:253;
            Handler.timerLag=first?390:100;
            Handler.stableLag=first?0:6;
            Handler.hold=first?789:0;
            Handler.blocked=true;
            Handler.asyncReads=0;
            Handler.stepIndex=0;
            Handler.steps=first?new int[]{16,76}:new int[]{1,11};
            v.scanLag=first?248:72;
            Messenger.slowFirstAck=!first;
            v.costs=first?new int[]{0,0,90,193,63,0,35,31,70,49,88}:
                          new int[]{0,0,49,52,69,0,26,73,45,68,76};
            Messenger.readyDelay=first?131:57;
            Messenger.commitDelay=first?68:53;
            Handler.earlyLag=first?56:81;
            Handler.secondDue=first?89:73;
            Handler.secondCost=first?48:66;
            target.actionHook=()->{
                SystemClock.now+=first?10:6;
                TabChecks.tree(v,page());
                new Handler(Looper.getMainLooper()).postDelayed(
                    ()->TabChecks.tree(v,peer,page(),item(i==0?X:Y,true)),first?360:620);
            };
        }else if(relay){
            boolean first=n==0;
            SystemClock.now+=first?1991:571;
            Messenger.beginDelay=first?622:234;
            Messenger.barrier=0;
            v.frameDelay=first?345:164;
            Handler.timerLag=first?190:0;
            Handler.stableLag=first?0:2;
            Handler.hold=first?729:0;
            Handler.blocked=true;
            Handler.fold=first;Handler.fixedBusy=control&&first;
            Handler.asyncReads=Handler.stepIndex=0;
            Handler.steps=first?new int[]{32,16}:new int[]{1,2};
            v.scanLag=first?188:50;
            v.costs=first?new int[]{0,0,101,83,179,0,64,67,93,113,113}:
                          new int[]{0,0,44,81,73,0,34,21,66,57,81};
            Messenger.readyDelay=first?74:62;
            Messenger.commitDelay=first?185:43;
            Handler.earlyLag=first?193:16;
            Handler.secondDue=first?273:130;
            Handler.secondCost=first?304:20;
            target.actionHook=()->{
                SystemClock.now+=first?8:4;
                TabChecks.tree(v,page());
                new Handler(Looper.getMainLooper()).postDelayed(
                    ()->TabChecks.tree(v,peer,page(),item(i==0?X:Y,true)),first?550:355);
            };
        }
        DualWatch.event(g,1);DualWatch.event(g,2);
        if(relay){
            Handler.advance(14000);
            Messenger.beginDelay=Messenger.readyDelay=Messenger.commitDelay=0;
            Handler.secondLag=AsyncTask.latency=0;
            Handler.steps=null;
            Handler.traffic=null;
            assert target.clicks==1 && peer.clicks==0:android.util.Log.timeline;
        }else{
            Handler.advance(600); // after first complete frame, before authorization challenge
            if(mode.equals("revoked"))store.clear(host,7);
            if(mode.equals("limitPost"))for(ActivityManager.AppTask other:am.tasks)
                if(other.info.taskId==103)other.info.isRunning=true;
            if(mode.equals("focus")||mode.equals("r26PostFocus"))v.focus(false);
            if(mode.equals("touch"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
            if(mode.equals("badPeer"))corrupt(plan(j));
            if(mode.equals("changed")||mode.equals("r26PostMark"))TabChecks.tree(v,item("other",false),target);
            if(mode.equals("repeat"))denied(i);
            Handler.advance(1000);
            boolean abort=List.of("revoked","focus","touch","badPeer","changed","limitPost","r26PostFocus","r26PostMark").contains(mode);
            assert peer.clicks==0 && target.clicks==(kept||abort?0:1):mode+android.util.Log.events;
            assert get(slots[i],"Binding")==null;
            if(!gap)TabChecks.tree(v,peer,page(),item(i==0?X:Y,true));
            Handler.advance(1800);
            assert get(slots[i],"Binding")==null;
            if(mode.equals("post"))TabChecks.tree(v,peer,target);
            Handler.advance(9500);
            if(abort||mode.equals("post")){
                assert store.present(host,7)==fenced && get(slots[i],"Binding")==null;
                return;
            }
        }
        assert AccessibilityNodeInfo.total==before+(kept?0:1) && v.queries.size()==(gap?12:10):v.queries;
        DualBinding binding=(DualBinding)get(slots[i],"Binding");
        assert binding!=null && binding.task==g.task && binding.action.equals(icons[i].target.action):android.util.Log.events;
        assert store.load(host,7).held(host,binding) && !Arrays.equals(permit,Files.readAllBytes(grant()));
        assert Arrays.equals(sibling,Files.readAllBytes(plan(j)));
        assert pins.requests==0 && pins.updates==0 && prompts==AlertDialog.prompts;
        DualWatch.event(g,3);
        if(timed) {
            System.out.println("COLD "+(Boolean.getBoolean("mt37")?"mt37":Boolean.getBoolean("mt38")?"mt38":"rc120")+" "+mode+" "+"AB".charAt(i)+
                " entry_to_launch_wall="+launched+" root_reads="+g.rootReads+" "+android.util.Log.timeline);
            assert launched>=(n==0?300:0);
            assert WindowChecks.has("cards_complete")==(n==0):android.util.Log.timeline;
            {
                assert WindowChecks.has("live_peer")==(n==1);
                assert WindowChecks.has("relay_verified")==(n==1 && relay);
                if(relay){
                    boolean first=n==0;
                    String log=android.util.Log.timeline.toString();
                    if(!busy && !fold37)assert Handler.stepIndex==2 && Handler.secondDue==0:log;
                    assert Handler.asyncReads==(fold37&&!old?4:3):log;
                    assert GapChecks.time("sample_late")-GapChecks.time("sample_mid")>=96:log;
                    assert GapChecks.time("sample_end")-GapChecks.time("sample_late")>=96:log;
                    assert GapChecks.time("sample_end")-GapChecks.time("candidate")>=1000:log;
                    if(fold37){
                        assert GapChecks.time("resumed")== (first?2959:1064):log;
                        assert GapChecks.time("begin")== (first?2995:1174):log;
                        assert GapChecks.time("guest")== (first?4129:1445):log;
                        assert GapChecks.time("frame_queued")== (first?4195:1552):log;
                        assert WindowChecks.has("focus_race")==!old:log;
                        assert GapChecks.time("candidate")== (first?4290:old?1672:1624):log;
                        assert GapChecks.time("stable")-GapChecks.time("candidate")>=1000:log;
                        assert GapChecks.time("positive")== (first?6164:old?3302:3254):log;
                        assert WindowChecks.has("entry_read")==!old && WindowChecks.has("pending_draft")==!old:log;
                        assert WindowChecks.has("gap_page_zero") && WindowChecks.has("gap_recovered"):log;
                    }else if(busy){
                        int delta=first&&!Handler.fixedBusy?77:0;
                        assert GapChecks.time("guest")== (first?2557:1276):log;
                        assert GapChecks.time("candidate")== (first?3195:1500):log;
                        assert GapChecks.time("sample_mid")== (first?3968:2001):log;
                        assert WindowChecks.has("busy_pair")==first:log;
                        assert GapChecks.time("stable")== (first?5472:2570)-delta:log;
                        assert GapChecks.time("action_call")== (first?5732:2676)-delta:log;
                        assert WindowChecks.has("busy_gap")==first:log;
                        assert GapChecks.time("gap_page_zero")== (first?6503:3039)-delta:log;
                        assert GapChecks.time("positive")== (first?6903:3543)-delta-(delta>0?178:0):log;
                    }else if(full){
                        assert GapChecks.time("guest")== (first?4506:1666):log;
                        assert GapChecks.time("candidate")== (first?5295:1991):log;
                        assert GapChecks.time("positive")== (first?7742:4031):log;
                    } else {
                        int delta=control||!first?0:284;
                        assert GapChecks.time("begin")== (first?1991:571);
                        assert GapChecks.time("guest")== (first?2613:805):log;
                        assert GapChecks.time("frame")== (first?2958:969):log;
                        assert GapChecks.time("candidate")== (first?3146:1019):log;
                        assert GapChecks.time("sample_mid")== (first?4375:1521):log;
                        assert GapChecks.time("stable")== (first?5102:2097)-delta:log;
                        assert GapChecks.time("action_call")== (first?5361:2202)-delta:log;
                        assert GapChecks.time("gap_page_zero")== (first?5846:2476)-delta:log;
                        assert GapChecks.time("positive")== (first?6490:2647)-delta-(delta>0?177:0):log;
                        assert GapChecks.time("check_one")== (first?7262:4072)-delta:log;
                        assert GapChecks.time("check_two")== (first?9175:5929)-delta:log;
                        assert GapChecks.time("final_check")== (first?10682:7986)-delta:log;
                        assert WindowChecks.has("late_pair")==first:log;
                        assert WindowChecks.has("gap_advanced")==first:log;
                    }
                    assert GapChecks.time("positive")==GapChecks.time("gap_recovered");
                    assert GapChecks.time("final_check")>GapChecks.time("check_two");
                    assert GapChecks.time("bound")>=GapChecks.time("verified") && WindowChecks.has("released");
                }else{
                    assert android.util.Log.timeline.contains(gap?"event=positive ms=2116":"event=positive ms=1236");
                    if(gap)assert WindowChecks.has("gap_recovered") && WindowChecks.has("check_one") &&
                        WindowChecks.has("check_two") && WindowChecks.has("final_check");
                    assert android.util.Log.timeline.contains("event=bound ms=7100");
                }
            }
            android.util.Log.timeline.clear();
        }else hot(i,false);
        assert Activity.launched.size()==n+1 && peer.clicks==0;
    }

    static void hot(int i,boolean timed) throws Exception {
        AuraMainActivity g=apps[i];
        int moves=am.moved.size(),n=Activity.launched.size(),clicks=AccessibilityNodeInfo.total;
        int tasks=am.taskReads,pinCount=pins.pinReads;
        long moveStart=System.nanoTime();
        assert start(SourceChecks.actual(icons[i],i)).finished && am.moved.size()==moves+1 &&
            am.moved.get(moves)==g.task:mode+android.util.Log.events;
        DualWatch.event(g,2);
        long restored=(System.nanoTime()-moveStart)/1000000;
        DualWatch.event(g,3);
        if(timed){
            System.out.println("HOT "+(Boolean.getBoolean("mt37")?"mt37":Boolean.getBoolean("mt38")?"mt38":"rc120")+" "+mode+" "+"AB".charAt(i)+
                " entry_to_restored_wall="+restored+" "+android.util.Log.timeline);
            {
                boolean relay=mode.contains("Relay"),old=Boolean.getBoolean("mt38");
                if(!mode.equals("hotOnly")){
                    assert WindowChecks.has("live_pair");
                    boolean rejoin=relay && !mode.contains("Busy") && i==1;
                    assert WindowChecks.has("relay_verified")==rejoin;
                    assert WindowChecks.has("local_endpoints")==(!rejoin):android.util.Log.timeline;
                    assert WindowChecks.has("hot_check") && WindowChecks.has("hot_confirmed") && WindowChecks.has("pair_checked"):android.util.Log.timeline;
                    System.out.println("HOTREADS "+(old?"mt38":"rc120")+" "+mode+" "+"AB".charAt(i)+
                        " tasks="+(am.taskReads-tasks)+" pins="+(pins.pinReads-pinCount));
                }
                assert !WindowChecks.has("gap_read");
                assert WindowChecks.has("cards_stable") != mode.equals("hotOnly");
                assert android.util.Log.timeline.contains("event=restored ms=0");
                assert !android.util.Log.timeline.contains("event=launch ms=0");
            }
            android.util.Log.timeline.clear();
        }
        assert Activity.launched.size()==n && AccessibilityNodeInfo.total==clicks;
    }
    static ActivityManager.AppTask extra(int id){
        ActivityManager.AppTask x=am.new AppTask();
        x.info.taskId=id;
        x.info.baseIntent=new Intent(host,ProxyActivity.P0.class).setFlags(0x18082000)
            .setIdentifier("ms-dual-"+UUID.randomUUID());
        return x;
    }
    static void classify()throws Exception{
        int i=mode.equals("cardsB")?1:0;
        ActivityManager.AppTask x=extra(81);
        am.tasks.add(x);
        String issue="docs_extra",detail="extra=1";
        boolean late=false;
        switch(mode){
            case "cardsA":case "cardsB":
                for(int k=82;k<=86;k++)am.tasks.add(extra(k));
                detail="total=8 dual=8 distinct=8 a=1 b=1 fresh=0 extra=6 empty=0 single=6 other=0 running=6";
                break;
            case "cardsMixed":
                x.info.numActivities=0;x.info.isRunning=false;
                ActivityManager.AppTask y=extra(82),z=extra(83);
                y.info.isRunning=false;z.info.numActivities=2;z.info.baseIntent.setFlags(0);
                am.tasks.add(y);am.tasks.add(z);
                detail="extra=3 empty=1 single=1 other=1 running=1 proxy=1";break;
            case "cardsEmpty":
                x.info.numActivities=0;x.info.isRunning=false;
                detail="extra=1 empty=1 single=0 other=0 running=0";break;
            case "cardsLegacy":
                String owner=DualLedger.scope(7,false).toString();
                DualAudit.save(host,DualAudit.capture(host,icons[0].id,owner,7,icons[0].target.action,
                    x.info.baseIntent.key,x.info.baseIntent.cmp,81),
                    DualAudit.capture(host,icons[1].id,owner,7,icons[1].target.action,
                    cards[1].info.baseIntent.key,cards[1].info.baseIntent.cmp,42));
                detail="legacy=1";break;
            case "cardsUnreadable":x.info=null;issue="docs_unreadable";detail="unreadable=1";break;
            case "cardsDuplicate":am.tasks.add(x);issue="docs_duplicate";detail="duplicate=1";break;
            case "cardsNumber":x.info.taskId=41;issue="docs_number";detail="reused=1";break;
            case "cardsIdentity":am.tasks.remove(x);cards[0].info.baseIntent.setFlags(0);
                issue="docs_identity";detail="mismatch=1";break;
            case "cardsNoSeal":corrupt(grant());issue="permit_invalid";detail="a=0 b=0 fresh=0 extra=3";break;
            case "cardsLate":am.tasks.remove(x);late=true;
                BlackBoxCore.during=()->am.tasks.add(x);detail="extra=0";break;
            case "cardsPeer":am.tasks.remove(x);cards[1].info.numActivities=2;
                issue="docs_shape";detail="extra=0";break;
            case "cardsFocus":am.tasks.remove(x);issue="focus";detail="extra=0";break;
            case "cardsOrdinary":x.info.baseIntent.key="ordinary";detail="total=3 dual=2 distinct=2";break;
            default:throw new AssertionError(mode);
        }
        List<ActivityManager.AppTask> original=new ArrayList<>(am.tasks);
        byte[] seal=Files.readAllBytes(grant()),a=Files.readAllBytes(plan(0)),b=Files.readAllBytes(plan(1));
        String view=ColdCards.Companion.preview(host,7);
        List<String> events=android.util.Log.events;
        assert events.size()==1 && events.get(0).contains(detail):events;
        if(mode.equals("cardsNoSeal"))assert view.contains("无可验证");
        else if(!late && issue.startsWith("docs_") && !mode.equals("cardsOrdinary") && !mode.equals("cardsPeer"))assert view.contains(issue):view;
        assert am.tasks.equals(original) && BlackBoxCore.prepares==0 && Activity.launched.isEmpty()
            && am.moved.isEmpty() && AccessibilityNodeInfo.total==0;
        events.clear();
        if(mode.equals("cardsOrdinary")){run(0);assert am.tasks.contains(x);return;}
        if(mode.equals("cardsFocus")){
            DualEntryActivity entry=new DualEntryActivity();
            entry.window.decor.focus=false;entry.setIntent(icons[i].target);entry.onCreate(null);entry.onResume();
            for(int t=0;t<850&&!entry.finished;t++)Thread.sleep(10);
            assert entry.finished;
        }else denied(i);
        if(late)original.add(x);
        assert am.tasks.equals(original) && BlackBoxCore.prepares==(late?1:0) && Activity.launched.isEmpty()
            && am.moved.isEmpty() && AccessibilityNodeInfo.total==0:events;
        assert Arrays.equals(seal,Files.readAllBytes(grant())) && Arrays.equals(a,Files.readAllBytes(plan(0)))
            && Arrays.equals(b,Files.readAllBytes(plan(1)));
        assert !events.contains("event=stale_icon");
        if(mode.equals("cardsNoSeal"))assert events.contains("event=permit_invalid"):events;
        else assert events.contains("slot="+"AB".charAt(i)+" event=cold_block_"+issue):events;
        if(mode.equals("cardsA")||mode.equals("cardsB")){
            assert events.size()==5 && events.get(2).endsWith("event=permit_verified")
                && events.get(3).contains(detail):events;
            System.out.println(events);
        }
    }
    // Synthetic One UI sample. Same six keys across isolated JVMs, no task handles
    // or process state can survive the copy. Task 90 is the ordinary management UI.
    static String extraKey(int k){return "ms-dual-00000000-0000-4000-8000-00000000000"+k;}
    static void limited()throws Exception{
        List<ActivityManager.AppTask> outside=new ArrayList<>();
        ActivityManager.AppTask manage=am.new AppTask();
        manage.info.taskId=90;manage.info.baseIntent=new Intent(host,MainActivity.class);
        am.tasks.add(manage);
        for(int k=0;k<6;k++){
            ActivityManager.AppTask x=extra(100+k);
            x.info.baseIntent.key=extraKey(k);
            x.info.numActivities=0;x.info.isRunning=false;
            am.tasks.add(x);outside.add(x);
        }
        ActivityManager.AppTask x=outside.get(3);
        ColdPermit p=store.load(host,7);
        byte[] seal=Files.readAllBytes(grant()),a=Files.readAllBytes(plan(0)),b=Files.readAllBytes(plan(1));
        String detail="total=9 dual=8 distinct=8 a=1 b=1 fresh=0 extra=6 empty=6 single=0 other=0 running=0 proxy=0 legacy=0 duplicate=0 reused=0 mismatch=0 unreadable=0";
        String view=ColdCards.Companion.preview(host,7);
        assert android.util.Log.events.contains("event=card_counts "+detail):android.util.Log.events;
        android.util.Log.events.clear();
        Path limit=ColdChecks.path("mt25-"+DualLedger.scope(7,false));
        boolean init=mode.equals("limitSeed")||mode.equals("limitDialog");
        assert !init==p.hasLimit(host);
        if(init){
            assert view.contains("docs_extra");
            ColdCards shown=p.proposal(host);
            if(mode.equals("limitDialog")){
                x.info.baseIntent.key="ms-dual-"+UUID.randomUUID();
                try{p.enableLimit(host,shown);throw new AssertionError();}catch(IllegalStateException expected){}
                assert !Files.exists(limit);
            }else{
                denied(0);
                assert android.util.Log.events.contains("slot=A event=cold_block_docs_extra");
                p.enableLimit(host,shown);
                assert Files.size(limit)==32 && ColdCards.Companion.preview(host,7).contains("两次扫描一致");
                System.out.println("PASS mt25 precheck "+detail);
            }
        }else if(mode.contains("-")||mode.equals("limitPost")){
            assert view.contains("两次扫描一致"):view;
            String order=mode.equals("limitPost")?"A":mode.substring(mode.indexOf('-')+1);
            Collections.reverse(am.tasks);
            for(char c:order.toCharArray()){
                int i=c-'A';
                byte[] old=Files.readAllBytes(limit);
                run(i);
                assert android.util.Log.events.contains("slot="+c+" event=cold_limit_verified");
                if(mode.equals("limitPost"))break;
                assert !Arrays.equals(old,Files.readAllBytes(limit));
                assert cards[i].removals==1 && !am.tasks.contains(cards[i]);
                assert am.tasks.size()==9;
                assert ColdCards.Companion.preview(host,7).contains("两次扫描一致");
            }
            if(mode.equals("limit-A")){
                DualBinding left=(DualBinding)get(slots[0],"Binding");
                List<String> saved=Files.readAllLines(launcher);
                saved.set(2,left.key);
                Files.write(launcher,saved);
            }
            if(order.length()==2){
                DualBinding left=(DualBinding)get(slots[0],"Binding"),right=(DualBinding)get(slots[1],"Binding");
                assert lab.tabPair(host,7,-1)!=null;
                Files.write(launcher,List.of(left.id,left.action,left.key,right.id,right.action,right.key));
            }
        }else{
            String reason="docs_active";
            boolean prepared=false;
            switch(mode){
                case "limitSingle":x.info.numActivities=1;break;
                case "limitRunning":x.info.isRunning=true;break;
                case "limitTop":x.info.topActivity=x.info.baseIntent.cmp;break;
                case "limitVisible":x.info.visible=true;break;
                case "limitBase":x.info.baseActivity=x.info.baseIntent.cmp;break;
                case "limitRoute":x.info.baseIntent.action="route";reason="docs_route";break;
                case "limitSelector":x.info.baseIntent.selector=icons[0].target;reason="docs_route";break;
                case "limitTarget":cards[0].info.baseIntent.pkg="other";reason="docs_route";break;
                case "limitProxy":x.info.baseIntent.cmp=new ComponentName(host,MainActivity.class);reason="docs_proxy";break;
                case "limitProxySwap":x.info.baseIntent.cmp=new ComponentName(host,ProxyActivity.P1.class);reason="limit_changed";break;
                case "limitFlags":x.info.baseIntent.flags|=1;reason="docs_flags";break;
                case "limitTransition":BlackBoxCore.during=()->{cards[0].info.numActivities=0;cards[0].info.isRunning=false;};
                    prepared=true;reason="docs_transition";break;
                case "limitPeerDrift":BlackBoxCore.during=()->cards[1].info.isRunning=false;
                    prepared=true;reason="docs_transition";break;
                case "limitSplit":case "limitLockDrift":
                    // Both original slots share one file lock. After A alone
                    // renews and exits the next JVM observes distinct locks.
                    boolean shared=p.getPlans().get(0).getLife().equals(p.getPlans().get(1).getLife());
                    assert shared==mode.equals("limitLockDrift");
                    Path oldLock=ColdChecks.path("mt19-life-"+p.getPlans().get(0).getLife());
                    BlackBoxCore.during=()->{try{Files.delete(oldLock);}catch(Exception e){throw new AssertionError(e);}};
                    prepared=true;reason=shared?"peer_lock_unknown":"target_lock_changed";break;
                case "limitTruncated":Files.write(limit,new byte[8]);reason="limit_read";break;
                case "limitAlias":x.info.origActivity=x.info.baseIntent.cmp;reason="docs_active";break;
                case "limitUnmarked":manage.info.baseIntent=extra(105).info.baseIntent.setIdentifier(null);
                    reason="docs_unmarked";break;
                case "limitFake":x.info.baseIntent.key="ms-dual-"+new UUID(0,55);reason="docs_proxy";break;
                case "limitSwap":x.info.baseIntent.key="ms-dual-"+UUID.randomUUID();reason="limit_changed";break;
                case "limitReuse":x.info.taskId=41;reason="docs_number";break;
                case "limitDuplicate":x.info.baseIntent.key=extraKey(2);reason="docs_duplicate";break;
                case "limitThird":manage.info.taskId=x.info.taskId;reason="docs_number";break;
                case "limitRead":x.info=null;reason="docs_unreadable";break;
                case "limitMissing":am.tasks.remove(cards[1]);reason="docs_pair";break;
                case "limitNoTarget":am.tasks.remove(cards[0]);reason="docs_pair";break;
                case "limitCorrupt":corrupt(limit);reason="limit_changed";break;
                case "limitOff":store.disableLimit(host,7);reason="docs_extra";break;
                case "limitBoot":Settings.Global.count++;cards[0].info.isRunning=false;cards[1].info.isRunning=false;reason="limit_boot";break;
                case "limitScope":Files.delete(ColdChecks.path("user-7/.mt3-owner"));DualLedger.scope(7,true);reason=null;break;
                case "limitPin":icons[1].enabled=false;reason=null;break;
                case "limitProof":Files.delete(ColdChecks.path("mt19-life-"+p.getPlans().get(0).getLife()));reason="target_lock_unknown";break;
                case "limitCollision":BlackBoxCore.forcedKey=x.info.baseIntent.key;prepared=true;reason="new_collision";break;
                case "limitLate":BlackBoxCore.during=()->x.info.isRunning=true;prepared=true;break;
                case "limitLateOff":BlackBoxCore.during=()->{try{store.disableLimit(host,7);}catch(Exception e){throw new AssertionError(e);}};
                    prepared=true;reason="limit_revoked";break;
                case "limitScan":
                    int[] calls={0};
                    BlackBoxCore.during=()->am.onRead=()->{
                        if(++calls[0]==2)x.info.baseIntent.key="ms-dual-"+UUID.randomUUID();
                    };
                    prepared=true;reason="docs_changed";break;
                default:throw new AssertionError(mode);
            }
            denied(0);
            assert BlackBoxCore.prepares==(prepared?1:0):android.util.Log.events;
            if(reason!=null)assert android.util.Log.events.contains("slot=A event=cold_block_"+reason):mode+android.util.Log.events;
        }
        if(!mode.contains("-")&&!mode.equals("limitPost")){
            assert Activity.launched.isEmpty() && am.moved.isEmpty() && AccessibilityNodeInfo.total==0;
            assert cards[0].removals==0 && cards[1].removals==0;
            assert Arrays.equals(a,Files.readAllBytes(plan(0))) && Arrays.equals(b,Files.readAllBytes(plan(1)));
            if(!mode.equals("limitScope"))assert Arrays.equals(seal,Files.readAllBytes(grant()));
        }
        assert am.tasks.contains(manage) && manage.calls==0 && manage.removals==0;
        for(int k=0;k<6;k++){
            ActivityManager.AppTask t=outside.get(k);
            assert am.tasks.contains(t) && t.calls==0 && t.removals==0;
            if(mode.contains("-"))assert t.info.taskId==100+k && t.info.baseIntent.key.equals(extraKey(k))
                && t.info.numActivities==0 && !t.info.isRunning && t.info.topActivity==null;
        }
        assert pins.requests==0 && pins.updates==0;
    }
    static void check()throws Exception{
        restore();
        if(mode.startsWith("r26")){RestartChecks.test();return;}
        if(mode.startsWith("limit")){limited();return;}
        if(mode.startsWith("cards")){classify();return;}
        switch(mode){
            case "locked":KeyguardManager.locked=true;break;
            case "beforeUnlock":UserManager.unlocked=false;break;
            case "missingKey":Store.unavailable=true;break;
            case "corrupt":corrupt(grant());break;
            case "wrongBoot":Settings.Global.count--;break;
            case "tamper":corrupt(plan(1));break;
            case "missingLock":Files.delete(ColdChecks.path("mt19-life-"+store.load(host,7).getPlans().get(0).getLife()));break;
            case "revoke":store.clear(host,7);break;
            case "forget":DualLedger.forget(host,0);break;
            case "scope":Files.delete(ColdChecks.path("user-7/.mt3-owner"));DualLedger.scope(7,true);break;
            case "icon":icons[1].enabled=false;break;
            case "redirect":icons[0].target.action+="x";break;
            case "task":cards[0].info.numActivities=2;break;
            case "peer":cards[1].info.numActivities=2;break;
            case "reuse":cards[0].info.baseIntent.key="ms-dual-"+UUID.randomUUID();break;
            case "duplicate":am.tasks.add(cards[0]);break;
            case "third":
                ActivityManager.AppTask extra=am.new AppTask();
                extra.info.taskId=99;
                extra.info.baseIntent=new Intent(host,ProxyActivity.P0.class)
                    .setFlags(0x18082000).setIdentifier("ms-dual-"+UUID.randomUUID());
                am.tasks.add(extra);break;
            case "invalidMac":
                byte[] altered=Files.readAllBytes(plan(0));
                altered[11]^=1;
                System.arraycopy(java.security.MessageDigest.getInstance("SHA-256").digest(
                    Arrays.copyOf(altered,altered.length-32)),0,altered,altered.length-32,32);
                Files.write(plan(0),altered);break;
            case "bootRunning":break;
            case "noService":BlackBoxCore.waits=99;break;
            case "late":BlackBoxCore.waits=2;run(0);return;
            case "staleRelay":BlackBoxCore.stale=true;run(0);return;
            case "managerAgain":case "peerNoRelay":
                run(0);
                ((Binder)((Messenger)get(slots[0],"Observer")).getBinder()).responding=false;
                slots[0]=null;
                if(mode.equals("peerNoRelay")){BlackBoxCore.server=new DualRelay();denied(1);assert BlackBoxCore.prepares==1;return;}
                run(1);assert lab.tabPair(host,7,-1)!=null;return;
            default:
                String order=mode.substring(mode.indexOf('-')+1);
                if(!order.matches("A|B|AB|BA"))order="A";
                for(char c:order.toCharArray())run(c-'A');
                if(order.length()==2){
                    assert lab.tabPair(host,7,-1)!=null;
                    DualBinding a=(DualBinding)get(slots[0],"Binding"),b=(DualBinding)get(slots[1],"Binding");
                    Files.write(launcher,List.of(a.id,a.action,a.key,b.id,b.action,b.key));
                }
                return;
        }
        denied(0);
        assert BlackBoxCore.prepares==0 && am.tasks.contains(cards[0]) && am.tasks.contains(cards[1]);
        assert AccessibilityNodeInfo.total==0;
    }
    public static void main(String[] args)throws Exception{
        mode=args[0];
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);slots=(Object[])f.get(null);
        if(List.of("seed","manager","guest","hotOnly").contains(mode))seed();else check();
        System.out.println((mode.startsWith("r26")?"PASS mt26 ":mode.startsWith("limit")?"PASS mt25 ":mode.startsWith("cards")?"PASS mt24 ":"PASS mt23 ")+mode+" launches="+Activity.launched.size()+" clicks="+AccessibilityNodeInfo.total);
    }
}
