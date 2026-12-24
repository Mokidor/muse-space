package top.niunaijun.blackboxa.view.main;

import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.app.*;
import top.niunaijun.blackbox.DualWatch;
import top.niunaijun.blackbox.BlackBoxCore;
import java.util.*;
import java.lang.reflect.*;
import top.niunaijun.blackbox.SpacePin;
import top.niunaijun.blackbox.app.BActivityThread;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;

public final class SourceChecks {
    static final String uri="https://agent.meta.ai/space/CaSe?color=AbC%2Ba&x=1#Exact";
    static final ShortcutInfo[] original=new ShortcutInfo[5];
    static ShortcutInfo input(int i,String raw){
        ShortcutInfo guest=new ShortcutInfo();
        guest.id="original-"+i;
        guest.label="Same title";
        if(raw!=null)guest.target=Intent.parseUri(raw,1);
        return guest;
    }
    static ShortcutInfo publish(int i){
        ShortcutInfo guest=input(i,uri+i);
        ShortcutInfo pin=Rewrite.run(guest,false);
        assert pin.id.equals("b_7_com.facebook.aura_original-"+i);
        assert pin.label.equals(guest.label);
        assert pin.target.cmp.type()==DualEntryActivity.class;
        assert pin.target.action.startsWith(SpacePin.PREFIX);
        assert !pin.target.action.contains("CaSe");
        assert (pin.target.flags&0x18800000)==0x18800000;
        assert pin.target.getStringExtra("target_intent_uri").equals(uri+i);
        assert pin.target.action.equals(Rewrite.run(guest,true).target.action);
        pins.saved.put(pin.id,pin);
        original[i]=pin;
        return pin;
    }
    static Intent actual(ShortcutInfo pin,int i){
        return Boolean.getBoolean("native.source")?original[i].target:pin.target;
    }
    static void convert(Pair pair,boolean primary)throws Exception{
        DualBinding binding=pair.binding;
        ShortcutInfo source=publish(pair.index);
        if(primary)pins.saved.remove(binding.id);
        DualLedger.link(host,binding.icon,source.target.action,binding.action,primary);
        assert binding.action.equals(MusePins.INSTANCE.resolve(host,source.target.action,pins.getPinnedShortcuts()));
    }

    static void limits()throws Exception{
        MarkChecks.setup();
        var source=new AuraMainActivity();source.task=31;
        DualWatch.event(source,2);
        var nodes=new android.view.accessibility.AccessibilityNodeInfo[11];
        for(int i=0;i<nodes.length;i++)nodes[i]=MarkChecks.item("limit-"+i,i==9);
        TabChecks.tree(source.window.decor,nodes);
        assert nonce(request(0,false))==null;
        TabChecks.tree(source.window.decor,Arrays.copyOf(nodes,10));
        var pin=publish(0);
        assert first(pin)!=null;
        DualWatch.paused(source);
        assert start(pin.target).finished && AlertDialog.prompts==0;
        var doc=Activity.launched.get(0);
        var g=new AuraMainActivity();g.task=63;
        var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
        DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,true);
        nodes=Arrays.copyOf(nodes,10);
        nodes[9]=MarkChecks.item("limit-9",false);
        Collections.reverse(Arrays.asList(nodes));
        TabChecks.tree(g.window.decor,nodes);
        DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(1350);
        assert nodes[0].clicks==1 && android.view.accessibility.AccessibilityNodeInfo.total==1;
        nodes[0]=MarkChecks.item("limit-9",true);
        TabChecks.tree(g.window.decor,nodes);android.os.Handler.advance(12000);
        assert extra.idle() && records.load(host,7,pin.target.action)!=null;
        System.out.println("PASS 10 visible Space tags reordered, 11 rejected without truncation");
    }

    static void emptyReset()throws Exception{
        DualLab.INSTANCE.show(host,()->7);
        for(int i=0;i<500 && AlertDialog.prompts==0;i++)Thread.sleep(20);
        assert AlertDialog.prompts==1 && "Reset shortcut".equals(AlertDialog.title);
        assert AlertDialog.message.equals("No Space shortcuts found for this profile. Open a Space in Muse and choose Add shortcut.");
        assert "Done".equals(AlertDialog.positive) && AlertDialog.neutral==null;
        assert pins.updates==0 && pins.requests==0 && Activity.launched.isEmpty();
        System.out.println("PASS English Reset shortcut empty state without pin or record changes");
    }

    static void legacy()throws Exception{
        ShortcutInfo old=publish(0);
        Intent view=old.target;
        view.setComponent(new android.content.ComponentName(host,ShortcutActivity.class));
        view.setAction(Intent.ACTION_MAIN);
        var m=MusePins.INSTANCE;
        var clone=new ShortcutInfo();
        clone.id="b_7_com.facebook.aura_clone";
        clone.target=new Intent(host,ShortcutActivity.class).setAction(Intent.ACTION_MAIN)
            .putExtra("pkg",SpacePin.MUSE).putExtra("userId",7);
        pins.saved.put(clone.id,clone);
        assert m.candidates(host,8).isEmpty();
        assert m.candidates(host,7).equals(List.of(old));
        assert m.repairOne(host,7,old,()->false)==MusePins.Result.UNAVAILABLE;
        assert pins.updates==0;
        pins.ignore=true;
        assert m.repairOne(host,7,old,()->true)==MusePins.Result.UNAVAILABLE;
        assert pins.updates==0;
        pins.ignore=false;
        assert m.repairOne(host,7,old,()->true)==(android.os.Build.VERSION.SDK_INT>=34?
            MusePins.Result.ADD:MusePins.Result.UPDATED);
        assert pins.updates==1 && pins.requests==0;
        assert pins.last.id.equals(old.id);
        assert m.valid(host,pins.last.target.action,pins.getPinnedShortcuts());
        assert (uri+0).equals(pins.last.target.getStringExtra("target_intent_uri"));
        assert DualLedger.read(host,0)==null && DualLedger.read(host,1)==null;
        assert Activity.launched.isEmpty() && AlertDialog.prompts==0;
        assert pins.saved.get(clone.id)==clone;
        System.out.println("PASS one-tap legacy repair skips clone and other user, handles focus loss and ignored updates");
        var other=publish(1);
        var third=publish(2);
        other.enabled=false;
        third.target.setFlags(0).putExtra(NONCE,"keep-it");
        for(var pin:m.candidates(host,7))m.repairOne(host,7,pin,()->true);
        assert pins.updates==2 && pins.last.id.equals(third.id);
        assert pins.last.target.getStringExtra(NONCE).equals("keep-it");
        assert (uri+2).equals(pins.last.target.getStringExtra("target_intent_uri"));
        assert (pins.last.target.flags&0x18810000)==0x18810000;
        for(var pin:m.candidates(host,7))m.repairOne(host,7,pin,()->true);
        assert pins.updates==2 && pins.requests==0 && !other.enabled;
        System.out.println("PASS mixed identical names, third pin flag repair, nonce preserved, repeat without writes");
        pins.saved.clear();
        var older=publish(0);
        older.target.setFlags(0);
        var manager=DualLab.INSTANCE;
        manager.show(host,()->7);
        for(int i=0;i<500 && AlertDialog.prompts==0;i++)Thread.sleep(20);
        assert AlertDialog.prompts==1 && AlertDialog.message.contains("Checked 1 shortcut."):AlertDialog.message;
        assert pins.updates==3 && pins.requests==0 && Activity.launched.isEmpty();
        assert AlertDialog.message.contains("Add shortcut") && !AlertDialog.message.contains("CaSe");
        assert "Reset shortcut".equals(AlertDialog.title) && "Done".equals(AlertDialog.positive);
        assert "Clear records".equals(AlertDialog.neutral);
        System.out.println("PASS menu runs repair before its only result dialog, no incoming URI disclosed");
    }

    static void repair()throws Exception{
        Pair a=new Pair(0,41),b=new Pair(1,42);
        ShortcutInfo old=a.pin();
        b.pin();
        convert(a,false);convert(b,true);
        ShortcutInfo pinned=original[0];
        String previous=old.target.action;
        assert start(pinned.target).finished;a.resume();
        assert top.niunaijun.blackbox.DualRelay.publish(0,7,a.binding.id,null);
        ShortcutInfo renewed=a.pin();
        assert !renewed.target.action.equals(previous);
        assert renewed.id.equals(old.id) && pins.requests==2 && pins.updates==1;
        assert pins.saved.get(pinned.id)==pinned;
        assert a.binding.action.equals(DualLedger.read(host,0).bound):"stale alias after explicit same-icon repair";
        assert start(pinned.target).finished;a.resume();
        assert start(original[1].target).finished;b.resume();
        assert am.moved.equals(List.of(41,41,42));
        reject(old.target);
        assert am.moved.size()==3;
        System.out.println("PASS original Muse alias follows verified repair, previous action denied, B unchanged");

        // Replay the 1.2.1 failure state: the system holds the newer action
        // but the association still points at the original private action.
        DualLedger ledger=DualLedger.read(host,0);
        DualLedger.link(host,ledger,pinned.target.action,previous,false);
        String untouched=DualLedger.read(host,1).bound;
        assert start(pinned.target).finished;a.resume();
        assert am.moved.equals(List.of(41,41,42,41));
        assert renewed.target.action.equals(DualLedger.read(host,0).bound);
        DualLedger.link(host,ledger,pinned.target.action,previous,false);
        System.out.println("PASS stale alias repaired on tap and original task restored without a dialog");
        assert MusePins.INSTANCE.repairOne(host,7,pinned,()->true)==MusePins.Result.UPDATED;
        assert MusePins.INSTANCE.repairOne(host,7,pinned,()->true)==MusePins.Result.CHECKED;
        assert DualLedger.read(host,1).bound.equals(untouched) && pins.updates==1;
        assert start(pinned.target).finished;a.resume();
        assert am.moved.equals(List.of(41,41,42,41,41));
        System.out.println("PASS explicit repair of stale 1.2.1 record restores original alias");

        DualBinding next=new DualBinding(0,a.state,a.binding.key,a.binding.proxy,DualLedger.read(host,0));
        int updates=pins.updates;
        pinned.enabled=false;
        assert DualPins.INSTANCE.publish(host,next)==DualPins.Result.FAILED;
        pinned.enabled=true;
        pins.saved.remove(pinned.id);
        assert DualPins.INSTANCE.publish(host,next)==DualPins.Result.FAILED;
        pins.saved.put(pinned.id,pinned);
        assert pins.updates==updates;
        pins.ignore=true;
        assert DualPins.INSTANCE.publish(host,next)==DualPins.Result.FAILED;
        pins.ignore=false;
        assert DualLedger.read(host,0).bound.equals(a.binding.action);
        assert pins.requests==2 && pins.updates==updates;
        System.out.println("PASS missing/disabled source and ineffective launcher update cannot rotate the association");
    }

    static final SpaceSessions extra=SpaceSessions.INSTANCE;
    static final SessionRecovery.Companion records=SessionRecovery.Companion;
    static final String[] tags={"tab-a","tab-b","tab-c","tab-d","tab-e"};
    static android.view.accessibility.AccessibilityNodeInfo[] tabs(AuraMainActivity g,int active,int count){
        var nodes=new android.view.accessibility.AccessibilityNodeInfo[count];
        for(int k=0;k<count;k++) nodes[k]=MarkChecks.item(tags[k],k==active);
        TabChecks.tree(g.window.decor,nodes);
        return nodes;
    }

    static void seedExtras()throws Exception{
        MarkChecks.setup();
        for(int i=0;i<5;i++){
            var p=publish(i);
            assert start(p.target).finished;
            Intent doc=Activity.launched.get(i);
            AuraMainActivity g=new AuraMainActivity();g.task=41+i;
            DualWatch.attach(g.task,BlackBoxCore.observer,doc.key);
            var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
            DualWatch.event(g,1);DualWatch.event(g,2);DualWatch.event(g,3);
            assert doc.key.startsWith("ms-space-") && AlertDialog.prompts==i;
            assert records.undecided(host,7,p.target.action);
            tabs(g,i,Math.max(2,i+1));
            android.os.Handler.advance(120000); // no countdown between Home and next desktop tap
            assert start(p.target).finished && am.moved.get(i)==g.task;
            assert AlertDialog.prompts==i+1;
            assert !extra.idle():android.util.Log.events;
            DualWatch.event(g,2);
            android.os.Handler.advance(2700);
            var grant=records.load(host,7,p.target.action);
            assert extra.idle() && grant!=null:android.util.Log.events;
            assert !grant.valid(host);
            DualWatch.event(g,3);

        }
        assert android.view.accessibility.AccessibilityNodeInfo.total==0 && AlertDialog.prompts==5;
        assert DualLedger.read(host,0)==null && DualLedger.read(host,1)==null;
        System.out.println("PASS A through E use identical registration, one confirmation per icon after two minutes, no slots");
        System.out.println("PASS live locks block cold launches, registration performs no selection");
    }

    static void recoverExtras(String mode)throws Exception{
        MarkChecks.setup();
        for(int i=0;i<5;i++)publish(i);
        boolean again=mode.contains("Again");
        if(mode.contains("Boot")) android.provider.Settings.Global.count+=again?2:1;
        int[] order=mode.contains("Reverse")?new int[]{4,3,2,1,0}:new int[]{2,3,4,0,1};
        for(int i:order){
            Intent pin=original[i].target;
            var saved=records.load(host,7,pin.action);
            assert saved!=null;
            int n=Activity.launched.size();
            if(mode.equals("extraSwap")){
                java.nio.file.Path dir=host.getNoBackupFilesDir().toPath();
                String d=original[3].target.action;
                var donor=dir.resolve("space-restore-v1-7-"+d.substring(d.lastIndexOf('.')+1));
                var recipient=dir.resolve("space-restore-v1-7-"+pin.action.substring(pin.action.lastIndexOf('.')+1));
                java.nio.file.Files.copy(donor,recipient,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                assert start(pin).finished && Activity.launched.size()==n;
                System.out.println("PASS D grant cannot open C even under same user and title");return;
            }
            if(mode.equals("extraConflict")){
                var conflict=am.new AppTask();conflict.info.taskId=41+i;
                conflict.info.baseIntent=new Intent("test").setIdentifier("different");am.tasks.add(conflict);
                assert !saved.valid(host) && start(pin).finished && Activity.launched.size()==n && am.moved.isEmpty();
                System.out.println("PASS recycled task number blocks cold launch");return;
            }
            if(mode.equals("extraLostLock")){
                java.nio.file.Files.delete(host.getNoBackupFilesDir().toPath().resolve("mt19-life-"+saved.getLife()));
                assert !saved.valid(host) && start(pin).finished && Activity.launched.size()==n;
                System.out.println("PASS missing lock does not prove guest death");return;
            }
            if(mode.equals("extraCorrupt")){
                var f=new java.io.File(host.getNoBackupFilesDir(),"space-restore-v1-7-"+pin.action.substring(pin.action.lastIndexOf('.')+1));
                PermitChecks.corrupt(f.toPath());
                assert start(pin).finished && Activity.launched.size()==n;
                System.out.println("PASS corrupt per-icon grant rejected");return;
            }
            assert saved.valid(host);
            if(mode.equals("extraBootFlags"))pin.setFlags(0);
            assert start(pin).finished;
            if(mode.equals("extraBootFlags")){
                assert pins.updates==n+1 && pins.last.id.equals(original[i].id) && pins.requests==0;
                assert pins.last.target.getStringExtra("target_intent_uri").equals(uri+i);
            }
            assert Activity.launched.size()==n+1:android.util.Log.events;
            Intent doc=Activity.launched.get(n);
            assert doc.key.startsWith("ms-space-") && doc.watch==1;
            AuraMainActivity g=new AuraMainActivity();g.task=(again?71:51)+i;
            var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
            if(mode.startsWith("extraBootLink")) android.content.Context.linkMode="slowLink";
            if(mode.equals("extraCheckDenied"))android.content.Context.linkMode="denied";
            if(mode.equals("extraCheckEndpoint"))android.content.Context.linkMode="wrongLink";
            if(mode.equals("extraCheckTimeout"))android.content.Context.linkMode="silent";
            DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,true);
            boolean wrong=mode.equals("extraWrong"), kept=mode.equals("extraKept");
            var nodes=tabs(g,wrong?1:kept?i:-1,5);
            if(mode.equals("extraDuplicate"))TabChecks.tree(g.window.decor,MarkChecks.item(tags[i],false),MarkChecks.item(tags[i],false),nodes[0]);
            if(mode.equals("extraMissing"))TabChecks.tree(g.window.decor,nodes[0],nodes[1]);
            if(mode.equals("extraBootSlow") || mode.equals("extraBootReorder") || mode.equals("extraBootExpired")){
                TabChecks.tree(g.window.decor,nodes[i==0?1:0]);
            }
            if(mode.startsWith("extraBootRetry"))TabChecks.tree(g.window.decor,nodes[0],nodes[1]);
            if(mode.equals("extraDoorTimeout")) TabChecks.tree(g.window.decor,nodes[0]);
            if(mode.startsWith("extraDoorStay")) nodes=tabs(g,i,5);
            if(mode.startsWith("extraBootLoading"))
                for(var node:nodes){node.clickable=false;node.enabled=false;node.action=false;}
            if(mode.equals("extraBootPartial")) TabChecks.tree(g.window.decor,nodes[i]);
            if(mode.equals("extraBootFrame")) g.window.decor.frameDelay=16;
            if(mode.startsWith("extraCheck")){
                String test=mode.substring("extraCheck".length());
                var v=g.window.decor;
                if(test.equals("Lost"))android.content.Context.connection.onServiceDisconnected(doc.cmp);
                if(test.equals("Refresh"))nodes[i].mode=3;
                if(test.equals("Query"))v.root.failQuery=true;
                if(test.startsWith("Id")){
                    if(!test.equals("IdKnown") && !test.equals("IdLost"))v.root.window=-1;
                    if(test.equals("IdAfter") || test.startsWith("IdFull")){
                        if(test.equals("IdFullKept"))nodes=tabs(g,i,5);
                        for(var node:nodes)node.window=-1;
                    }else if(test.startsWith("IdPartial")){
                        nodes[0].window=-1;TabChecks.tree(v,nodes[0]);
                    }else v.root.children=new android.view.accessibility.AccessibilityNodeInfo[0];
                }
                DualWatch.event(g,1);DualWatch.event(g,2);
                if(test.equals("Root"))g.root=false;
                if(test.equals("Token"))v.token=new android.os.Binder();
                if(test.equals("Detach"))v.attachment.onViewDetachedFromWindow(v);
                int layers=switch(test){
                    case "Wrap","Input","Focus","Back","Unrelated" -> 1;
                    case "Four" -> 4;
                    case "Five" -> 5;
                    default -> 0;
                };
                if(test.equals("Unrelated"))g.window.setCallback(g.window.base);
                for(int nLayer=0;nLayer<layers;nLayer++)
                    g.window.setCallback(new androidx.appcompat.view.WindowCallbackWrapper(g.window.getCallback()));
                if(test.equals("Subclass"))g.window.setCallback(new androidx.appcompat.view.WindowCallbackWrapper(g.window.getCallback()){
                    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e){return true;}
                });
                if(test.equals("Input"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                if(test.equals("Focus"))g.window.callback.onWindowFocusChanged(false);
                if(test.startsWith("Id")){
                    android.os.Handler.advance(test.equals("IdAfter")?85:test.equals("IdPartialSlow")?5500:300);
                    assert v.root.queries>0;
                    int beforeAssignment=v.root.queries;
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                    if(test.equals("IdToken") || test.equals("IdFullToken"))v.token=new android.os.Binder();
                    if(test.equals("IdFullTouch"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                    if(test.equals("IdFullFocus"))g.window.callback.onWindowFocusChanged(false);
                    v.root.window=test.equals("IdKnown")?2:test.equals("IdLost")?-1:1;
                    if(test.equals("IdSwap")){
                        android.os.Handler.advance(300);v.root.window=2;
                    }
                    nodes=tabs(g,(test.equals("IdFullKept")||test.equals("IdFullRole"))?i:-1,5);
                    if(test.equals("IdFullOrder"))Collections.reverse(Arrays.asList(nodes));
                    if(test.equals("IdFullGrowth")){
                        nodes=Arrays.copyOf(nodes,6);nodes[5]=MarkChecks.item("tab-f",false);
                        TabChecks.tree(v,nodes);
                    }
                    if(test.equals("IdPartialRemoved"))nodes[0]=MarkChecks.item("tab-f",false);
                    for(var node:nodes)node.window=v.root.window;
                    if(test.equals("IdFullMixed"))nodes[0].window=-1;
                    if(test.equals("IdFullRepeat")){
                        android.os.Handler.advance(160);v.root.window=2;
                        for(var node:nodes)node.window=2;
                    }
                    if(test.equals("IdAfter")||test.equals("IdFullLate")){
                        android.os.Handler.advance(383);
                        assert android.view.accessibility.AccessibilityNodeInfo.total==0:v.queries;
                        assert v.root.queries-beforeAssignment>=2:v.queries;
                        android.os.Handler.advance(320+224);
                        assert nodes[i].clicks==1 && v.root.queries-beforeAssignment>=5:v.queries;
                        assert v.queries.get(beforeAssignment+3)-v.queries.get(beforeAssignment)>=384:v.queries;
                    }
                }
                android.os.Handler.advance(1500);
                if(test.equals("IdFullKept")){
                    android.os.Handler.advance(11000);
                    assert extra.idle() && extra.recentChecks().endsWith("verified"):extra.recentChecks();
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                }else if(java.util.List.of("Wrap","Four","Id","Back","IdPartial","IdPartialSlow","IdAfter","IdFullLate").contains(test)){
                    assert nodes[i].clicks==1:extra.recentChecks()+android.util.Log.timeline;
                    tabs(g,i,5);android.os.Handler.advance(11000);
                    assert extra.idle() && extra.recentChecks().endsWith("verified");
                    if(test.equals("Back")){
                        assert g.backs.pending!=null;g.backs.pending.onBackInvoked();
                        assert g.parked==1 && g.nativeBack==0;
                    }else if(!test.startsWith("Id")){
                        g.window.callback.dispatchKeyEvent(new android.view.KeyEvent());
                        assert g.window.forwarded==1 && g.backs.pending==null;
                    }
                    assert android.view.accessibility.AccessibilityNodeInfo.total==1;
                }else{
                    String reason=switch(test){
                        case "Five","Unrelated","Subclass" -> "scan_callback_changed";
                        case "Input" -> "input";
                        case "Focus" -> "window_left";
                        case "Token","IdToken" -> "scan_window_changed";
                        case "Root" -> "not_task_root";
                        case "IdKnown","IdSwap","IdFullRepeat" -> "node_id_replaced";
                        case "IdLost" -> "node_id_lost";
                        case "IdFullToken" -> "scan_window_changed";
                        case "IdFullFocus" -> "window_left";
                        case "IdFullTouch" -> "input";
                        case "IdFullOrder","IdFullGrowth" -> "target_unmatched";
                        case "IdFullRole" -> "row_changed";
                        case "IdFullMixed" -> "scan_failed";
                        case "IdPartialRemoved" -> "scan_failed";
                        case "Denied" -> "link_refused";
                        case "Endpoint" -> "endpoint_changed";
                        case "Lost" -> "link_lost";
                        case "Detach" -> "detached";
                        case "Refresh" -> "refresh_failed";
                        case "Timeout" -> "link_timeout";
                        case "Query" -> "query_open";
                        default -> throw new AssertionError(test);
                    };
                    android.os.Handler.advance(31000);
                    assert extra.idle() && extra.recentChecks().endsWith(reason):test+" "+extra.recentChecks()+android.util.Log.timeline;
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                }
                System.out.println("PASS cold guard "+test+" "+extra.recentChecks().replace("\n","/")+" actions="+android.view.accessibility.AccessibilityNodeInfo.total);return;
            }
            if(mode.startsWith("extraAttach")){
                String which=mode.substring("extraAttach".length());
                android.os.Messenger.beginDelay=400;
                var win=g.window;
                var root=win.decor;
                root.attached=false;root.token=null;root.focus=false;
                DualWatch.event(g,1);DualWatch.event(g,2);
                DualWatch.afterResume(g);
                var pending=root.observer.attachListener;
                android.view.Window.Callback app=which.equals("Replace")?
                    new android.view.Window.Callback(){}:
                    new androidx.appcompat.view.WindowCallbackWrapper(win.getCallback());
                win.setCallback(app);
                if(which.equals("Pause"))DualWatch.paused(g);
                if(which.equals("Supersede"))assert start(original[3].target).finished && Activity.launched.size()==2;
                android.os.Handler.advance(which.equals("Timeout")?9000:which.equals("Deadline")?8300:
                        which.equals("Late")?3500:80);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                if(which.equals("Decor"))win.decor=new android.view.View();
                if(which.equals("Null"))win.setCallback(null);
                root.attached=true;root.token=new android.os.Binder();
                if(pending!=null)pending.onWindowAttached();
                assert root.observer.attachListener==null;
                root.focus(true);
                if(which.equals("Token"))root.token=new android.os.Binder();
                if(which.equals("Changed"))win.setCallback(new androidx.appcompat.view.WindowCallbackWrapper(app));
                if(which.equals("Input"))win.callback.dispatchTouchEvent(new android.view.MotionEvent());
                if(which.equals("Focus"))win.callback.onWindowFocusChanged(false);
                if(which.equals("Grant"))original[i].enabled=false;
                android.os.Handler.advance(1500);
                int total=android.view.accessibility.AccessibilityNodeInfo.total;
                if(which.equals("Replace") || which.equals("Wrap") || which.equals("Late") || which.equals("Back")){
                    assert total==1 && nodes[i].clicks==1:extra.recentChecks()+android.util.Log.events;
                    tabs(g,i,5);android.os.Handler.advance(10000);
                    assert extra.idle() && extra.recentChecks().contains("verified");
                    if(which.equals("Back")){
                        assert g.backs.pending!=null;
                        g.backs.pending.onBackInvoked();
                        assert g.parked==1 && g.nativeBack==0;
                    }else{
                        win.callback.dispatchKeyEvent(new android.view.KeyEvent());
                        if(!which.equals("Replace"))assert win.forwarded==1;
                    }
                    assert win.getCallback()==app;
                    assert android.view.accessibility.AccessibilityNodeInfo.total==1;
                }else{
                    assert total==0:android.util.Log.events;
                    String reason=switch(which){
                        case "Timeout" -> "attach_timeout";
                        case "Deadline" -> "guard_timeout";
                        case "Changed" -> "callback_changed";
                        case "Token" -> "window_changed";
                        case "Decor","Null" -> "attach_changed";
                        case "Input" -> "early_input";
                        case "Focus" -> "early_focus_loss";
                        case "Supersede" -> "superseded";
                        default -> "";
                    };
                    assert extra.recentChecks().contains(reason):extra.recentChecks();
                    if(which.equals("Pause") || which.equals("Timeout"))assert win.getCallback()==app;
                    if(which.equals("Supersede"))assert !extra.idle();
                    android.os.Handler.advance(61000);
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                }
                System.out.println("PASS first attach "+which+" actions="+total+" "+extra.recentChecks().replace("\n","/"));return;
            }
            if(mode.startsWith("extraBegin")){
                String test=mode.substring("extraBegin".length());
                int delay=switch(test){
                    case "Cold" -> 3400;
                    case "Slow" -> 7400;
                    case "Expired" -> 9200;
                    case "Input","Focus","Window","Stop","Supersede" -> 900;
                    default -> 0;
                };
                android.os.Messenger.beginDelay=delay;
                DualWatch.event(g,1);
                if(test.equals("Grant")){
                    var f=new java.io.File(host.getNoBackupFilesDir(),"space-restore-v1-7-"+pin.action.substring(pin.action.lastIndexOf('.')+1));
                    PermitChecks.corrupt(f.toPath());
                }
                if(test.equals("Task"))card.info.numActivities=2;
                if(test.equals("Scan")||test.equals("NoAck"))TabChecks.tree(g.window.decor,nodes[0]);
                if(test.equals("NoAck"))android.os.Messenger.dropStarted=true;
                if(test.equals("BadAck"))android.os.Messenger.tamperStarted=true;
                DualWatch.event(g,2);
                if(test.equals("Input"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                if(test.equals("Focus"))g.window.callback.onWindowFocusChanged(false);
                if(test.equals("Window"))g.window.setCallback(null);
                if(test.equals("Supersede")){
                    assert start(original[3].target).finished && Activity.launched.size()==2 && !extra.idle();
                    android.os.Handler.advance(2500);
                    assert !extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0:extra.recentChecks();
                    assert extra.recentChecks().contains("superseded");
                    System.out.println("PASS previous BEGIN cannot authorize a late action");return;
                }
                if(test.equals("Stop")||test.equals("Scan")||test.equals("NoAck")){
                    android.os.Handler.advance(test.equals("Stop")?200:2000);
                    android.os.Messenger.dropReports=true;DualWatch.paused(g);
                    android.os.Messenger.dropReports=false;DualWatch.event(g,3);
                }
                if(test.equals("Cold")||test.equals("Slow")||test.equals("BadAck")){
                    if(delay>0) {
                        android.os.Handler.advance(delay-1);
                        assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                    }
                    android.os.Handler.advance(1100);
                    assert nodes[i].clicks==1:extra.recentChecks()+android.util.Log.timeline;
                    tabs(g,i,5);android.os.Handler.advance(29000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1;
                    assert extra.recentChecks().equals("launch\nverified"):extra.recentChecks();
                }else{
                    android.os.Handler.advance(11000);
                    String reason=switch(test){
                        case "Expired" -> "guard_timeout";
                        case "Input" -> "early_input";
                        case "Focus" -> "early_focus_loss";
                        case "Window" -> "callback_missing";
                        case "Task" -> "task_unverified";
                        case "Grant" -> "grant_changed";
                        case "Scan" -> "scan_pending";
                        case "NoAck","Stop" -> "begin_pending";
                        default -> throw new AssertionError(test);
                    };
                    assert extra.idle() && extra.recentChecks().endsWith(reason):extra.recentChecks()+android.util.Log.events;
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                }
                System.out.println("PASS "+mode+" "+extra.recentChecks().replace("\n","/"));return;
            }
            if(mode.startsWith("extraLate")){
                boolean commit=mode.endsWith("Commit");
                android.os.Messenger.deferCold=commit;
                if(!commit)android.os.Messenger.readyDelay=900;
                DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(550);
                if(commit)assert android.os.Messenger.delayedCold!=null:android.util.Log.timeline;
                android.os.Messenger.deferCold=false;
                assert start(original[3].target).finished && Activity.launched.size()==2 && !extra.idle():extra.recentChecks();
                if(commit)android.os.Messenger.delayedCold.run();
                android.os.Handler.advance(1000);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0 && !extra.idle():extra.recentChecks();
                assert start(original[3].target).finished && Activity.launched.size()==2 && !extra.idle():extra.recentChecks();
                System.out.println("PASS late callback and duplicate new tap "+mode);return;
            }
            if(mode.startsWith("extraMixed")){
                int delay=Integer.parseInt(mode.substring(10));
                nodes[i].resource=null;
                for(var node:nodes){node.enabled=false;node.action=false;node.clickable=false;}
                DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(1500);
                for(var node:nodes)node.enabled=true;
                android.os.Handler.advance(delay-1500);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                nodes=tabs(g,-1,5);
                android.os.Handler.advance(2100);
                if(delay>18000){
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                    assert extra.recentChecks().contains("incomplete_tags"):extra.recentChecks();
                }else{
                    assert nodes[i].clicks==1:android.util.Log.timeline;
                    tabs(g,i,5);android.os.Handler.advance(12000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1;
                    assert extra.recentChecks().contains("verified");
                }
                System.out.println("PASS mixed "+delay+" ms, selections="+android.view.accessibility.AccessibilityNodeInfo.total);
                return;
            }
            if(mode.startsWith("extraChat")){
                boolean grow=mode.contains("Grow");
                if(grow)TabChecks.tree(g.window.decor,nodes[0],nodes[1],nodes[i]);
                else if(mode.endsWith("Leading"))TabChecks.tree(g.window.decor,nodes[4]);
                else if(mode.endsWith("Controls"))
                    for(var node:nodes){node.clickable=false;node.enabled=false;node.action=false;}
                else nodes[i].resource=mode.endsWith("Conflict")?nodes[1].tag:null;
                DualWatch.event(g,1);DualWatch.event(g,2);
                android.os.Handler.advance(grow?165:2500);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                if(mode.endsWith("Controls")){
                    for(var node:nodes)node.enabled=true;
                }
                if(mode.endsWith("Input"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                if(mode.endsWith("Revoke"))original[i].enabled=false;
                if(!grow)android.os.Handler.advance(3500);
                if(!mode.endsWith("Missing"))nodes=tabs(g,-1,5);
                if(mode.endsWith("Reorder"))TabChecks.tree(g.window.decor,nodes[1],nodes[0],nodes[2],nodes[3],nodes[4]);
                if(grow){
                    android.os.Handler.advance(350);
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                }
                if(mode.endsWith("Input") || mode.endsWith("Revoke") || mode.endsWith("Missing") ||
                        mode.endsWith("Reorder") || mode.endsWith("Conflict")){
                    android.os.Handler.advance(30000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                    if(mode.endsWith("Missing"))assert extra.recentChecks().contains("incomplete_tags");
                    System.out.println("PASS no selection "+mode);return;
                }
                android.os.Handler.advance(1700);
                assert nodes[i].clicks==1:android.util.Log.timeline;
                tabs(g,i,5);android.os.Handler.advance(12000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1;
                assert extra.recentChecks().contains("verified");
                System.out.println("PASS complete row after chat "+mode);return;
            }
            if(mode.startsWith("extraWait")){
                TabChecks.tree(g.window.decor,nodes[0]);
                DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(3600);
                assert !extra.idle();
                int before=android.widget.Toast.errors;
                if(!mode.endsWith("Active")){
                    android.os.Messenger.dropReports=!mode.endsWith("Normal");
                    DualWatch.paused(g);DualWatch.event(g,3);
                    android.os.Messenger.dropReports=false;
                }
                if(mode.endsWith("Invalid")){
                    original[3].enabled=false;
                    assert start(original[3].target).finished && !extra.idle();
                    assert Activity.launched.size()==1 && am.moved.isEmpty();
                    assert !extra.recentChecks().contains("superseded");
                    System.out.println("PASS invalid pin cannot interrupt a wait");return;
                }
                if(mode.endsWith("Same") || mode.endsWith("Active")){
                    nodes=tabs(g,-1,5);
                    assert start(pin).finished && Activity.launched.size()==1;
                    if(mode.endsWith("Active")){
                        assert am.moved.isEmpty() && extra.idle();
                        System.out.println("PASS live guest without STOP cannot be moved");return;
                    }
                    assert am.moved.equals(List.of(g.task)) && !extra.idle():extra.recentChecks();
                    assert extra.recentChecks().contains("stop_confirmed");
                    DualWatch.event(g,2);android.os.Handler.advance(1100);
                    assert nodes[i].clicks==1;tabs(g,i,5);android.os.Handler.advance(12000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1;
                    System.out.println("PASS same pin after lost reports, guest confirmed STOP");return;
                }
                if(mode.endsWith("Normal"))assert extra.idle();else assert !extra.idle();
                int elapsed=3600;
                int[] taps={6800,11200,14800,16000,17300,19500,21000,22600,23700};
                int[] icons={3,3,3,3,0,1,2,3,0};
                var guests=new AuraMainActivity[5];guests[i]=g;
                for(int k=0;k<taps.length;k++){
                    int index=icons[k];
                    android.os.Handler.advance(taps[k]-elapsed);elapsed=taps[k];
                    int count=Activity.launched.size(),moves=am.moved.size();
                    assert start(original[index].target).finished;
                    assert !extra.idle() && android.widget.Toast.errors==before:extra.recentChecks();
                    var next=guests[index];
                    if(next==null){
                        assert Activity.launched.size()==count+1 && moves==am.moved.size():extra.recentChecks();
                        next=guests[index]=new AuraMainActivity();next.task=80+index;
                        var intent=Activity.launched.get(count);
                        var item=am.new AppTask();item.info.taskId=next.task;item.info.baseIntent=intent;am.tasks.add(item);
                        DualWatch.attach(next.task,BlackBoxCore.observer,intent.key,true);
                        DualWatch.event(next,1);
                    }else assert Activity.launched.size()==count && am.moved.size()==moves+1 && am.moved.get(moves)==next.task;
                    var row=tabs(next,-1,5);
                    if(k<8)TabChecks.tree(next.window.decor,row[index==0?1:0]);
                    DualWatch.event(next,2);
                    if(k==8){
                        android.os.Handler.advance(1200);
                        assert row[index].clicks==1:extra.recentChecks();
                        tabs(next,index,5);android.os.Handler.advance(12000);
                        assert extra.idle() && extra.recentChecks().contains("verified");
                    }else{
                        android.os.Handler.advance(300);elapsed+=300;
                        android.os.Messenger.dropReports=mode.endsWith("All");
                        DualWatch.paused(next);DualWatch.event(next,3);
                        android.os.Messenger.dropReports=false;
                    }
                }
                assert Activity.launched.size()==4 && android.view.accessibility.AccessibilityNodeInfo.total==1;
                assert extra.recentChecks().split("\n").length<=12 && !extra.recentChecks().contains("http");
                System.out.println("PASS nine taps on four pins with old timers "+mode);return;
            }
            long tick=android.os.SystemClock.now;
            DualWatch.event(g,1);DualWatch.event(g,2);
            if(mode.startsWith("extraBootLoading")){
                android.os.Handler.advance(2400);
                assert !extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==n;
                if(mode.startsWith("extraBootLoadingSelected")){
                    boolean wrongTarget=mode.endsWith("Other");
                    nodes=tabs(g,wrongTarget?0:i,5);
                    android.os.Handler.advance(440);
                    assert g.backs.pending==null;
                    if(mode.endsWith("Revoke"))original[i].enabled=false;
                    if(mode.endsWith("Rollback"))tabs(g,-1,5);
                    android.os.Handler.advance(2400);
                    boolean expected=mode.equals("extraBootLoadingSelected");
                    assert (g.backs.pending!=null)==expected:"unexpected Back after placeholders "+mode;
                    if(expected){
                        g.backs.pending.onBackInvoked();
                        assert g.parked==1 && g.nativeBack==0;
                    }
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                    System.out.println("PASS preselected after placeholders without an action "+mode);return;
                }
                nodes=tabs(g,-1,5);
                if(mode.equals("extraBootLoadingChanged")){
                    TabChecks.tree(g.window.decor,nodes[1],nodes[0],nodes[2],nodes[3],nodes[4]);
                    android.os.Handler.advance(25000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                    System.out.println("PASS replaced placeholder order rejected before selection");return;
                }
            }
            if(mode.startsWith("extraDoor")){
                var v=g.window.decor;
                assert v.overlay.cover!=null && v.layout!=null && g.backs.pending==null;
                if(mode.endsWith("Early")){
                    g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                    assert v.overlay.cover==null && v.layout==null;
                    g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                    assert g.window.forwarded==0 && g.window.callback==g.window.base;
                    g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                    g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                    assert g.window.forwarded==2;
                    android.os.Handler.advance(8000);
                    assert nodes[i].clicks==0 && g.backs.pending==null;
                }else if(mode.endsWith("Timeout")){
                    android.os.Handler.advance(1590);
                    assert v.overlay.cover!=null;
                    android.os.Handler.advance(20);
                    assert v.overlay.cover==null && v.layout==null && g.backs.pending==null;
                }else if(mode.startsWith("extraDoorStay")){
                    android.os.Handler.advance(410);
                    assert v.overlay.cover==null && g.backs.pending==null && nodes[i].clicks==0;
                    if(mode.endsWith("Revoked"))original[i].enabled=false;
                    if(mode.endsWith("Input")){
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                    }
                    if(mode.endsWith("Revoked") || mode.endsWith("Input")){
                        android.os.Handler.advance(8000);
                        assert g.backs.pending==null && nodes[i].clicks==0 && g.parked==0;
                    }else{
                        android.os.Handler.advance(2790);
                        assert g.backs.pending!=null && nodes[i].clicks==0;
                        var back=g.backs.pending;
                        if(mode.endsWith("Tap")){
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                            assert g.backs.pending==null;
                            back.onBackInvoked();
                            assert g.parked==0 && g.nativeBack==0;
                        }else if(mode.endsWith("Home")){
                            DualWatch.paused(g);DualWatch.event(g,3);
                            assert start(pin).finished && am.moved.equals(List.of(g.task));
                            DualWatch.event(g,2);android.os.Handler.advance(9000);
                            assert g.backs.pending==null && nodes[i].clicks==0;
                        }else{
                            if(mode.endsWith("Drift"))tabs(g,0,5);
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(3));
                            back.onBackInvoked();
                            if(mode.endsWith("Drift"))assert g.nativeBack==1 && g.parked==0;
                            else{
                                assert g.parked==1 && g.nativeBack==0;
                                DualWatch.paused(g);DualWatch.event(g,3);
                                assert start(pin).finished && am.moved.equals(List.of(g.task));
                                DualWatch.event(g,2);android.os.Handler.advance(16);
                                assert g.backs.pending!=null && v.overlay.cover==null;
                                g.backs.pending.onBackInvoked();
                                assert g.parked==2;
                            }
                        }
                    }
                    assert Activity.launched.size()==1 && android.view.accessibility.AccessibilityNodeInfo.total==0;
                }else{
                    android.os.Handler.advance(455+224);
                    assert nodes[i].clicks==1 && g.backs.pending==null && v.overlay.cover!=null;
                    tabs(g,i,5);
                    android.os.Handler.advance(140);
                    assert v.overlay.cover==null && v.layout==null && g.backs.pending!=null;
                    var originalBack=g.backs.pending;
                    if(mode.contains("DoorTrace")){
                        android.os.Handler.advance(9000);
                        if(mode.contains("Park")) originalBack.onBackInvoked();
                        if(mode.contains("Touch")){
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                        }
                        assert (g.backs.pending!=null)==mode.contains("Home");
                        DualWatch.paused(g);DualWatch.event(g,3);
                        assert start(pin).finished && am.moved.equals(List.of(g.task));
                        var current=mode.contains("Chat")?tabs(g,-1,5):null;
                        android.os.Messenger.beginDelay=1;
                        DualWatch.event(g,2);
                        if(mode.contains("Replace")){
                            DualWatch.afterResume(g);
                            var replacement=new android.view.Window.Callback(){};
                            g.window.setCallback(replacement);
                            android.os.Handler.advance(1800);
                            assert g.window.getCallback()==replacement && v.overlay.cover==null;
                            assert extra.recentChecks().endsWith("callback_changed"):extra.recentChecks();
                            boolean expected=mode.contains("Park") && current==null;
                            assert (g.backs.pending!=null)==expected:mode;
                            if(current!=null)assert current[i].clicks==0;
                            if(expected){
                                var savedBack=g.backs.pending;
                                if(mode.endsWith("Redraw")){
                                    int taps=android.view.accessibility.AccessibilityNodeInfo.total;
                                    for(int pass=0;pass<2;pass++){
                                        var redrawn=tabs(g,i,5);
                                        android.os.Handler.advance(1100);
                                        assert redrawn[i].clicks==0 && g.backs.pending==savedBack;
                                        assert android.view.accessibility.AccessibilityNodeInfo.total==taps;
                                    }
                                }
                                if(mode.endsWith("Pause"))DualWatch.paused(g);
                                if(mode.endsWith("Drift"))tabs(g,0,5);
                                if(mode.endsWith("Token"))v.token=new android.os.Binder();
                                savedBack.onBackInvoked();
                                savedBack.onBackInvoked();
                                assert g.parked==((mode.endsWith("Replace")||mode.endsWith("Redraw"))?2:1);
                                assert g.backs.pending==null && g.window.getCallback()==replacement;
                            }
                            assert Activity.launched.size()==1;
                            System.out.println("PASS warm replacement Back only "+mode);return;
                        }
                        if(!mode.endsWith("Intact") && !mode.endsWith("Late"))g.window.setCallback(g.window.base);
                        DualWatch.afterResume(g);
                        if(mode.endsWith("Late"))g.window.setCallback(g.window.base);
                        android.os.Handler.advance(1100);
                        if(current!=null && current[i].clicks==1)tabs(g,i,5);
                        android.os.Handler.advance(9000);
                        assert extra.recentChecks().endsWith("verified"):extra.recentChecks();
                        assert current==null || current[i].clicks==1;
                        assert (g.backs.pending!=null)==(current!=null || mode.contains("Park"));
                        if(mode.endsWith("Late")){
                            int priorParks=g.parked;
                            g.backs.pending.onBackInvoked();
                            assert g.parked==priorParks+1 && g.backs.pending==null;
                        }
                        assert Activity.launched.size()==1;
                        System.out.println("PASS same delegate on warm resume "+mode);return;
                    }
                    if(mode.contains("Scroll") || mode.endsWith("Horizontal") || mode.endsWith("Tiny") ||
                            mode.endsWith("Long") || mode.endsWith("Multi")){
                        var cb=g.window.callback;
                        cb.dispatchTouchEvent(new android.view.MotionEvent(0));
                        cb.dispatchTouchEvent(new android.view.MotionEvent(mode.endsWith("Multi")?5:2,
                            mode.endsWith("Horizontal")?200:1, mode.endsWith("Tiny")?2:100,mode.endsWith("Long")?600:50));
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                        assert (g.backs.pending!=null)==mode.contains("Scroll");
                        if(mode.endsWith("Drift"))tabs(g,0,5);
                        originalBack.onBackInvoked();
                        assert g.parked==(mode.endsWith("Scroll")?1:0);
                        assert g.nativeBack==(mode.endsWith("Drift")?1:0);
                        assert nodes[i].clicks==1 && g.window.forwarded==3;
                        System.out.println("PASS Back after "+mode);return;
                    }
                    if(mode.endsWith("Tap")){
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                        assert g.window.forwarded==2 && g.backs.pending==null;
                        originalBack.onBackInvoked();
                        assert g.parked==0 && g.nativeBack==0;
                    }else if(mode.endsWith("Pause") || mode.endsWith("Lost")){
                        if(mode.endsWith("Pause"))DualWatch.paused(g);
                        else g.window.callback.onWindowFocusChanged(false);
                        assert g.backs.pending==null;
                        originalBack.onBackInvoked();
                        assert g.parked==0;
                    }else if(mode.endsWith("Drift") || mode.endsWith("Refused") || mode.endsWith("Window")){
                        if(mode.endsWith("Drift"))tabs(g,0,5);
                        if(mode.endsWith("Refused"))g.canPark=false;
                        if(mode.endsWith("Window"))v.token=new android.os.Binder();
                        originalBack.onBackInvoked();
                        assert g.parked==0 && g.nativeBack==1 && g.backs.pending==null;
                    }else{
                        if(mode.endsWith("Warm"))android.os.Handler.advance(9000);
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(3));
                        assert g.backs.pending==originalBack;
                        originalBack.onBackInvoked();
                        assert g.parked==1 && g.nativeBack==0 && g.backs.pending==null;
                        DualWatch.event(g,3);
                        assert start(pin).finished && am.moved.equals(List.of(g.task));
                        if(mode.endsWith("FastToken")) v.token=new android.os.Binder();
                        if(mode.endsWith("FastOrder")){
                            var reorder=tabs(g,i,5);
                            TabChecks.tree(v,reorder[1],reorder[0],reorder[2],reorder[3],reorder[4]);
                        }
                        if(mode.endsWith("FastForeign")) tabs(g,0,5);
                        int reads=v.queries.size();
                        // Android queues BEGIN on the guest Looper. Finish
                        // the synchronous resume stack before delivering it.
                        boolean queuedBegin=mode.contains("FastDelegate") || mode.endsWith("FastSwapped");
                        if (queuedBegin) android.os.Messenger.beginDelay=1;
                        DualWatch.event(g,2);
                        if (mode.endsWith("FastDelegate") || mode.endsWith("FastSwapped") ||
                                mode.endsWith("FastDelegateInput")) {
                            if (mode.endsWith("FastDelegateInput"))
                                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                            var cb=mode.endsWith("FastSwapped")?new android.view.Window.Callback(){}:g.window.base;
                            g.window.setCallback(cb);
                            DualWatch.afterResume(g);
                            if (!mode.endsWith("FastDelegate")) {
                                android.os.Handler.advance(31000);
                                assert g.window.getCallback()==cb && g.parked==1;
                                assert Activity.launched.size()==1 && nodes[i].clicks==1;
                                if(mode.endsWith("FastSwapped")){
                                    // The prior Back proof can restore only Back, even when
                                    // the callback changes before post-resume. No tab action.
                                    assert extra.recentChecks().endsWith("callback_changed"):extra.recentChecks();
                                    assert g.backs.pending!=null;
                                    var dispatch=g.backs.pending;
                                    dispatch.onBackInvoked();
                                    dispatch.onBackInvoked();
                                    assert g.parked==2 && g.window.getCallback()==cb && nodes[i].clicks==1;
                                }
                                assert g.backs.pending==null;
                                System.out.println("PASS veto replaced or interrupted navigation "+mode);return;
                            }
                        }
                        if(mode.endsWith("FastWrapped"))
                            g.window.setCallback(new androidx.appcompat.view.WindowCallbackWrapper(g.window.getCallback()));
                        android.os.Handler.advance(queuedBegin?17:16);
                        if(mode.endsWith("FastToken") || mode.endsWith("FastOrder") || mode.endsWith("FastForeign")){
                            android.os.Handler.advance(9000);
                            assert g.backs.pending==null && g.parked==1;
                        }else{
                            assert v.queries.size()==reads+1 && v.overlay.cover==null:extra.recentChecks()+android.util.Log.events;
                            assert g.backs.pending!=null:"visible parked page lacks immediate Back";
                            var quick=g.backs.pending;
                            int delay=mode.endsWith("200")?200:mode.endsWith("500")?500:
                                    mode.contains("Fast") && !mode.endsWith("1000")?0:1000;
                            android.os.Handler.advance(delay);
                            if(mode.endsWith("FastFocus")){
                                g.window.callback.onWindowFocusChanged(false);
                                quick.onBackInvoked();
                                assert g.parked==1 && g.backs.pending==null;
                            }else if(mode.endsWith("FastTap")){
                                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
                                quick.onBackInvoked();
                                assert g.parked==1 && g.backs.pending==null && g.nativeBack==0;
                            }else{
                                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(3));
                                if(mode.endsWith("FastChange")) tabs(g,0,5);
                                quick.onBackInvoked();
                                if(mode.endsWith("FastChange")){
                                    assert g.parked==1 && g.nativeBack==1;
                                }else{
                                    assert g.parked==2 && g.nativeBack==0;
                                    if(mode.endsWith("FastRepeat")){
                                        for(int round=0;round<3;round++){
                                            DualWatch.paused(g);DualWatch.event(g,3);
                                            assert start(pin).finished;
                                            DualWatch.event(g,2);android.os.Handler.advance(16);
                                            assert g.backs.pending!=null;
                                            g.backs.pending.onBackInvoked();
                                            assert g.parked==3+round;
                                        }
                                    }
                                }
                            }
                        }
                        android.os.Handler.advance(30000);
                        assert Activity.launched.size()==1 && g.backs.pending==null;
                        assert android.widget.Toast.errors==0;
                    }
                    assert android.view.accessibility.AccessibilityNodeInfo.total==1;
                    assert g.window.callback==g.window.base;
                }
                System.out.println("PASS document entrance "+mode);return;
            }
            if(mode.equals("extraBootLinkLost")){
                android.os.Handler.advance(335);
                g.window.callback.onWindowFocusChanged(false);
                android.os.Handler.advance(30000);
                assert g.window.decor.queries.isEmpty() && nodes[i].clicks==0 && extra.idle();
                System.out.println("PASS link ready then focus lost cancels queued read");return;
            }
            if(mode.equals("extraBootPartial")){
                android.os.Handler.advance(201);
                assert g.window.decor.queries.size()==3 && nodes[i].clicks==0;
                nodes=tabs(g,-1,5);
            }
            if(List.of("extraBootPace","extraBootLink","extraBootPartial","extraBootFrame").contains(mode)){
                for(int ms=0;ms<2000&&nodes[i].clicks==0;ms+=10)android.os.Handler.advance(10);
                long ms=android.os.SystemClock.now-tick;
                int first=mode.endsWith("Link")?346:mode.endsWith("Partial")?280:mode.endsWith("Frame")?16:32;
                System.out.println("SIMULATED "+mode+" to action ms="+ms);
                assert nodes[i].clicks==1 && ms>=first+384+224 && ms<first+394+224:android.util.Log.timeline;
                var reads=g.window.decor.queries;
                int offset=mode.endsWith("Partial")?3:0;
                assert reads.size()==5+offset:reads;
                for(int j=0;j<4;j++)assert reads.get(offset+j)-tick==first+128*j:reads;
                assert reads.get(offset+4)-tick>=first+384+224;
                System.out.println("PASS ready document verified four times plus fresh commit scan");return;
            }
            if(mode.startsWith("extraBootIdle")){
                android.os.Handler.advance(535+224);
                assert nodes[i].clicks==1 && g.window.decor.overlay.cover!=null;
                if(mode.endsWith("Lost"))g.window.callback.onWindowFocusChanged(false);
                if(!mode.endsWith("Late"))tabs(g,i,5);
                android.os.Handler.advance(74);
                if(mode.endsWith("Late")){
                    assert g.backs.pending==null && g.window.decor.overlay.cover!=null;
                    tabs(g,i,5);
                    android.os.Handler.advance(208);
                }
                assert g.window.decor.overlay.cover==null;
                assert (g.backs.pending!=null)==!mode.endsWith("Lost");
                android.os.Handler.advance(11000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1;
                assert records.load(host,7,pin.action).getLife().equals(saved.getLife())==mode.endsWith("Lost");
                System.out.println("PASS one action, bounded idle recheck "+mode);return;
            }
            if(mode.equals("extraBootGap")){
                for(int ms=0;ms<2000&&nodes[i].clicks==0;ms+=10)android.os.Handler.advance(10);
                assert nodes[i].clicks==1;
                TabChecks.tree(g.window.decor,MarkChecks.item(tags[i],true));
                android.os.Handler.advance(400);
                assert !extra.idle() && records.load(host,7,pin.action).getLife().equals(saved.getLife());
                tabs(g,i,5);
                android.os.Handler.advance(12500);
                assert extra.idle() && !records.load(host,7,pin.action).getLife().equals(saved.getLife());
                assert android.view.accessibility.AccessibilityNodeInfo.total==1;
                System.out.println("PASS transient singleton during five-tab transition waits for full evidence");return;
            }
            if(mode.equals("extraBootSlow") || mode.equals("extraBootReorder") || mode.equals("extraBootExpired")){
                android.os.Handler.advance(9000);
                assert android.view.accessibility.AccessibilityNodeInfo.total==n && !extra.idle():android.util.Log.events;
                if(mode.equals("extraBootReorder")){
                    TabChecks.tree(g.window.decor,nodes[1],nodes[0]);
                    android.os.Handler.advance(1000);
                    tabs(g,-1,5);android.os.Handler.advance(28000);
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0 && extra.idle();
                    System.out.println("PASS partial loading order changed, no selection");return;
                }
                if(mode.equals("extraBootExpired")){
                    android.os.Handler.advance(9500);
                    tabs(g,-1,5);android.os.Handler.advance(18000);
                    assert android.view.accessibility.AccessibilityNodeInfo.total==0 && extra.idle();
                    System.out.println("PASS no selection after bounded startup cutoff");return;
                }
                nodes=tabs(g,-1,5);
                android.os.Handler.advance(600);
            }
            if(mode.startsWith("extraBootRetry")){
                android.os.Handler.advance(30000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                DualWatch.event(g,3);
                nodes=tabs(g,-1,5);
                assert start(pin).finished && am.moved.equals(List.of(g.task)) && !extra.idle():android.util.Log.events;
                assert Activity.launched.size()==1 && AlertDialog.prompts==0;
                if(mode.equals("extraBootRetryLate"))android.os.Handler.advance(3600);
                DualWatch.event(g,2);
                if(mode.equals("extraBootRetryRevoke"))original[i].enabled=false;
                if(mode.equals("extraBootRetryRevoke") || mode.equals("extraBootRetryLate")){
                    android.os.Handler.advance(36000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                    System.out.println("PASS retry cancelled with expired ticket or disabled icon "+mode);return;
                }
            }
            android.os.Handler.advance(410);
            if(mode.equals("extraRevoke"))assert extra.clear(7);
            if(mode.equals("extraPin"))original[i].enabled=false;
            if(mode.equals("extraDrift"))TabChecks.tree(g.window.decor,nodes[1],nodes[0],nodes[2],nodes[3],nodes[4]);
            android.os.Handler.advance(950);
            if(wrong || List.of("extraRevoke","extraDrift","extraDuplicate","extraMissing","extraPin").contains(mode)){
                android.os.Handler.advance(33000);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0 && extra.idle();
                if(mode.equals("extraRevoke"))for(int k=2;k<5;k++)assert records.load(host,7,original[k].target.action)==null;
                System.out.println("PASS no action on "+mode);return;
            }
            for(int k=0;k<5;k++)assert nodes[k].clicks==((k==i&&!kept)?1:0):android.util.Log.events;
            tabs(g,i,5);
            if(mode.startsWith("extraRepeat")){
                boolean early=mode.contains("Early"),interrupt=mode.contains("Intent");
                android.os.Handler.advance(1200);
                if(early)g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                else android.os.Handler.advance(12000);
                assert extra.idle();
                boolean prior=records.load(host,7,pin.action).getLife().equals(saved.getLife());
                assert prior==early;
                DualWatch.event(g,DualWatch.STOPPED);
                android.os.Handler.advance(34000);
                if(interrupt) DualWatch.event(g,DualWatch.LOST);
                android.os.Handler.advance(129000);
                if(early)assert extra.reportForHelp().contains("target_seen_before_input");
                boolean retryAfter=mode.endsWith("Retry");
                if(mode.endsWith("Stack"))card.info.numActivities=2;
                if(mode.endsWith("Key"))doc.key="another";
                if(mode.endsWith("Life")||retryAfter)android.os.Messenger.wrongLife=true;
                if(mode.endsWith("Revoke"))android.os.Messenger.atCheck=()->original[i].enabled=false;
                if(mode.endsWith("Race")){var same=card;android.os.Messenger.atCheck=()->same.info.numActivities=2;}
                if(mode.endsWith("Dead"))g.dead=true;
                assert start(pin).finished;
                if(early && interrupt && !mode.endsWith("Intent")){
                    assert am.moved.isEmpty() && Activity.launched.size()==1:extra.reportForHelp();
                    if(!retryAfter){System.out.println("PASS stopped document rejected "+mode);return;}
                    android.os.Messenger.wrongLife=false;
                    assert start(pin).finished;
                }
                assert am.moved.equals(List.of(g.task)) && !extra.idle() && Activity.launched.size()==1:extra.reportForHelp();
                if(early&&interrupt)assert extra.reportForHelp().contains("tracking_recheck_input") && extra.recentChecks().contains("tracking_rechecked");
                DualWatch.event(g,DualWatch.RESUMED);
                android.os.Handler.advance(12000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==1:extra.reportForHelp();
                assert !records.load(host,7,pin.action).getLife().equals(saved.getLife());
                System.out.println("PASS revalidated same document "+mode);return;
            }
            if(mode.equals("extraQuickHome")){
                android.os.Handler.advance(1200);
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                assert extra.idle() && records.load(host,7,pin.action).getLife().equals(saved.getLife());
                var back=tabs(g,-1,5);
                DualWatch.event(g,3);
                assert start(pin).finished && am.moved.equals(List.of(g.task)) && AlertDialog.prompts==0;
                DualWatch.event(g,2);
                android.os.Handler.advance(1100);
                assert back[i].clicks==1 && Activity.launched.size()==1:"lost prior grant after early input";
                System.out.println("PASS early Back to chat, Home, tap reuses prior proof without learning chat");return;
            }
            android.os.Handler.advance(12000);
            var refreshed=records.load(host,7,pin.action);
            assert extra.idle() && !saved.getLife().equals(refreshed.getLife()):android.util.Log.events;
            assert !refreshed.valid(host);
            if(mode.startsWith("extraExit")){
                int toast=android.widget.Toast.errors;
                if(mode.equals("extraExitWarm") || mode.equals("extraExitStay")){
                    DualWatch.event(g,3);
                    var live=tabs(g,mode.endsWith("Stay")?i:-1,5);
                    assert start(pin).finished && am.moved.equals(List.of(g.task));
                    DualWatch.event(g,2);
                    android.os.Handler.advance(1000);
                    assert live[i].clicks==(mode.endsWith("Stay")?0:1):"warm selection";
                    assert Activity.launched.size()==1 && AlertDialog.prompts==0;
                    System.out.println("PASS live task reused, warm chat corrected, selected target untouched "+mode);
                    return;
                }
                if(mode.startsWith("extraExitHost")){
                    var oldObserver=(android.os.Binder)BlackBoxCore.observer;
                    int oldId=g.task;
                    DualWatch.event(g,3);
                    if(!mode.endsWith("Present"))am.tasks.remove(card);
                    if(!mode.endsWith("Stopped"))g.dead=true;
                    g.task=-1;
                    if(mode.endsWith("Rotate"))g.changing=true;
                    boolean missed=mode.contains("Late") || mode.endsWith("Stopped");
                    if(!missed)DualWatch.destroyed(g);
                    if(mode.endsWith("Reused")){
                        var other=am.new AppTask();other.info.taskId=oldId;
                        other.info.baseIntent=new Intent("another").setIdentifier("another");am.tasks.add(other);
                    }
                    if(mode.endsWith("Revoked"))original[i].enabled=false;
                    if(!mode.endsWith("Same")){
                        oldObserver.responding=false;
                        forgetHost();
                    }
                    if(mode.endsWith("BothGone"))BlackBoxCore.server=new top.niunaijun.blackbox.DualRelay();
                    if(mode.endsWith("ChangedBoot"))android.provider.Settings.Global.count++;
                    if(mode.endsWith("WrongBinder")){
                        var link=top.niunaijun.blackbox.DualRelay.read(2,7,pin.action);
                        if(link!=null){
                            link.putBinder("process",new android.os.Binder());
                            assert top.niunaijun.blackbox.DualRelay.publish(2,7,pin.action,link);
                        }
                    }
                    if(mode.endsWith("Forget"))assert extra.clear(7);
                    boolean ok=List.of("extraExitHostRebuild","extraExitHostSame","extraExitHostLate",
                            "extraExitHostLateSame").contains(mode);
                    int launches=Activity.launched.size();
                    assert start(pin).finished;
                    if(mode.endsWith("Forget")){
                        // A cleared pin can still open its setup document.
                        // No grant, motion of the old task or automatic tab selection.
                        assert am.moved.isEmpty() && records.load(host,7,pin.action)==null;
                        assert Activity.launched.size()==launches+1 && Activity.launched.get(launches).watch==0;
                        assert top.niunaijun.blackbox.DualRelay.read(2,7,pin.action)==null;
                        System.out.println("PASS cleared record cannot reauthorize the old target");return;
                    }
                    assert am.moved.isEmpty() && Activity.launched.size()==launches+(ok?1:0):mode+extra.recentChecks();
                    if(ok){
                        var intent=Activity.launched.get(launches);
                        assert intent.watch==1 && !intent.key.equals(doc.key);
                        assert top.niunaijun.blackbox.DualRelay.read(2,7,pin.action)==null;
                        var next=new AuraMainActivity();next.task=191;
                        var replacement=am.new AppTask();replacement.info.taskId=next.task;
                        replacement.info.baseIntent=intent;am.tasks.add(replacement);
                        DualWatch.attach(next.task,BlackBoxCore.observer,intent.key,true);
                        var row=tabs(next,-1,5);
                        DualWatch.event(next,1);DualWatch.event(next,2);android.os.Handler.advance(1350);
                        for(int k=0;k<5;k++)assert row[k].clicks==(k==i?1:0):extra.recentChecks();
                        tabs(next,i,5);android.os.Handler.advance(12000);
                        assert extra.recentChecks().endsWith("verified") && extra.idle();
                    }
                    System.out.println("PASS "+mode+" launches="+(Activity.launched.size()-launches));return;
                }
                for(int round=0;round<3;round++){
                    if (mode.equals("extraExitRemoved") || mode.equals("extraExitRemovedKnown") ||
                            mode.equals("extraExitRemovedPresent") || mode.equals("extraExitRecreate") ||
                            mode.equals("extraExitStranger") || mode.equals("extraExitMissingLive")) {
                        DualWatch.event(g,3);
                        if (mode.endsWith("Stranger")) {
                            var other = new AuraMainActivity(); other.task=-1; other.dead=true;
                            DualWatch.destroyed(other);
                        } else if (!mode.endsWith("MissingLive")) {
                            if (!mode.endsWith("Known")) g.task=-1;
                            g.dead=true;
                            g.changing=mode.endsWith("Recreate");
                            DualWatch.destroyed(g);
                        }
                        if (!mode.endsWith("Present")) am.tasks.remove(card);
                        if (!mode.equals("extraExitRemoved") && !mode.endsWith("Known")) {
                            int launches=Activity.launched.size();
                            assert start(pin).finished && Activity.launched.size()==launches && am.moved.isEmpty();
                            System.out.println("PASS reject ambiguous removal "+mode); return;
                        }
                    }else if(mode.equals("extraExitDetached") && round==0){
                        DualWatch.event(g,3);
                        g.finish();g.task=-1;
                        DualWatch.destroyed(g);
                    }else{
                        if(!mode.equals("extraExitLost"))g.finish();
                        DualWatch.event(g,mode.equals("extraExitLost")?4:3);
                    }
                    if(!mode.equals("extraExitStill"))am.tasks.remove(card);
                    if(mode.equals("extraExitReuse")){
                        var conflict=am.new AppTask();conflict.info.taskId=g.task;
                        conflict.info.baseIntent=new Intent("another").setIdentifier("another");am.tasks.add(conflict);
                    }
                    if(mode.equals("extraExitRevoked"))original[i].enabled=false;
                    int before=Activity.launched.size();
                    assert start(pin).finished;
                    if(List.of("extraExitLost","extraExitStill","extraExitReuse","extraExitRevoked").contains(mode)){
                        assert Activity.launched.size()==before && am.moved.isEmpty();
                        System.out.println("PASS no relaunch "+mode);return;
                    }
                    assert Activity.launched.size()==before+1:"blocked after confirmed finish, old document gone, guest alive";
                    Intent fresh=Activity.launched.get(before);
                    assert !doc.key.equals(fresh.key) && fresh.watch==1 && am.moved.isEmpty();
                    g=new AuraMainActivity();g.task=101+round;
                    card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=fresh;am.tasks.add(card);
                    DualWatch.attach(g.task,BlackBoxCore.observer,fresh.key,true);
                    var next=tabs(g,-1,5);
                    DualWatch.event(g,1);DualWatch.event(g,2);
                    android.os.Handler.advance(410);
                    if(mode.equals("extraExitRace")){ var clash=am.new AppTask();clash.info.taskId=51+i;clash.info.baseIntent=doc;am.tasks.add(clash); }
                    if(mode.equals("extraExitInput"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                    android.os.Handler.advance(550);
                    if(mode.equals("extraExitRace") || mode.equals("extraExitInput")){
                        assert next[i].clicks==0 && extra.idle() && android.widget.Toast.errors==toast;
                        System.out.println("PASS precommit cancellation "+mode);return;
                    }
                    assert next[i].clicks==1:android.util.Log.events;
                    for(int j=0;j<5;j++)if(j!=i)assert next[j].clicks==0;
                    tabs(g,i,5);
                    if(round==0){
                        android.os.Handler.advance(mode.startsWith("extraExitTracked")?2450:1200);
                        g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                    }
                    android.os.Handler.advance(11000);
                    assert extra.idle() && android.widget.Toast.errors==toast && AlertDialog.prompts==0;
                    assert records.load(host,7,pin.action).getLife().equals(refreshed.getLife());
                    if(round==0 && mode.startsWith("extraExitTracked")){
                        assert extra.reportForHelp().contains("target_seen_before_input"):extra.reportForHelp();
                        DualWatch.event(g,DualWatch.STOPPED);
                        android.os.Handler.advance(375000);
                        DualWatch.event(g,DualWatch.LOST);
                        android.os.Handler.advance(3816000);
                        assert extra.recentChecks().contains("tracking_paused");
                        var resumed=tabs(g,mode.endsWith("Selected")?i:-1,5);
                        if(mode.endsWith("Revoke"))android.os.Messenger.atCheck=()->original[i].enabled=false;
                        if(mode.endsWith("Race")){var same=card;android.os.Messenger.atCheck=()->same.info.numActivities=2;}
                        if(mode.endsWith("Life"))android.os.Messenger.wrongLife=true;
                        if(mode.endsWith("Stack"))card.info.numActivities=2;
                        if(mode.endsWith("Boot"))android.provider.Settings.Global.count++;
                        if(mode.endsWith("Foreign"))fresh.key="changed";
                        if(mode.endsWith("Old")){var clash=am.new AppTask();clash.info.taskId=51+i;clash.info.baseIntent=doc;am.tasks.add(clash);}
                        if(mode.contains("Relay")){
                            ((android.os.Binder)BlackBoxCore.observer).responding=false;
                            forgetHost();
                        }
                        assert start(pin).finished;
                        assert Activity.launched.size()==before+1 && card.removals==0;
                        if(!mode.endsWith("Chat") && !mode.endsWith("Selected")){
                            assert am.moved.isEmpty() && extra.idle():extra.reportForHelp();
                            System.out.println("PASS rejected changed reopened task "+mode);return;
                        }
                        assert am.moved.equals(List.of(g.task)) && !extra.idle():extra.reportForHelp();
                        DualWatch.event(g,DualWatch.RESUMED);
                        android.os.Handler.advance(1250);
                        for(int j=0;j<5;j++)assert resumed[j].clicks==((j==i && mode.endsWith("Chat"))?1:0):extra.reportForHelp();
                        tabs(g,i,5);android.os.Handler.advance(12000);
                        assert extra.idle() && extra.recentChecks().endsWith("verified"):extra.reportForHelp();
                        assert AlertDialog.prompts==0 && android.widget.Toast.errors==toast;
                        System.out.println("PASS interrupted same-process reopen "+mode);return;
                    }
                }
                System.out.println("PASS three Back/reopen cycles in same guest, early touch, no error or extra enrollment");return;
            }
            if(mode.equals("extraBootRetry")){
                assert android.view.accessibility.AccessibilityNodeInfo.total==1 && Activity.launched.size()==1;
                System.out.println("PASS automatic repair in the same stopped task after failed boot verification");return;
            }
            DualWatch.event(g,3);
            assert start(pin).finished && am.moved.get(n)==g.task;
            DualWatch.event(g,2);DualWatch.event(g,3);
        }
        assert AlertDialog.prompts==0 && Activity.launched.size()==5;
        System.out.println("PASS all five recover and warm reentry "+mode);
    }

    static final String NONCE=top.niunaijun.blackbox.PinCapture.EXTRA;
    static String nonce(ShortcutInfo p){return p.target.getStringExtra(NONCE);}
    static ShortcutInfo request(int i,boolean update){
        return Rewrite.run(input(i,uri+i),update);
    }
    static FirstPage first(ShortcutInfo p){
        return FirstPage.Companion.find(host,7,p.target.action);
    }
    static void makeFresh(boolean persist)throws Exception{
        var current=new AuraMainActivity();current.task=17;
        DualWatch.event(current,2);
        var list=new ArrayList<String>();
        for(int i=0;i<5;i++){
            tabs(current,i,5);
            assert nonce(request(i,true))==null;
            var pin=request(i,false);
            assert nonce(pin)!=null:"no observed selection at pin index "+i;
            assert first(pin)==null:"an unconfirmed request is not an icon";
            pins.saved.put(pin.id,pin);
            assert first(pin)!=null;
            tabs(current,(i+1)%5,5);
            var update=request(i,true);
            assert nonce(update).equals(nonce(pin));
            pins.saved.put(update.id,update);
            original[i]=update;
            list.add(nonce(update));
        }
        assert current.window.decor.queries.size()==10;
        DualWatch.paused(current);
        assert android.view.accessibility.AccessibilityNodeInfo.total==0;
        if(persist)java.nio.file.Files.write(host.getNoBackupFilesDir().toPath().resolve("test-launcher"),list);
        System.out.println("PASS five selected pages on ordinary Muse window, updates preserve targets, zero actions at pin");
    }
    static void firstRun(String mode)throws Exception{
        MarkChecks.setup();
        if(mode.equals("firstBoot")){
            android.provider.Settings.Global.count++;
            var saved=java.nio.file.Files.readAllLines(host.getNoBackupFilesDir().toPath().resolve("test-launcher"));
            for(int i=0;i<5;i++)publish(i).target.putExtra(NONCE,saved.get(i));
        } else {
            makeFresh(mode.equals("firstSeed"));
            if(mode.equals("firstSeed"))return;
        }
        for(int i:new int[]{3,2,0,4,1}){
            var p=original[i];
            var grant=first(p);
            assert grant!=null;
            assert records.load(host,7,p.target.action)==null;
            int n=Activity.launched.size();
            Intent click=new Intent(host,DualEntryActivity.class).setAction(p.target.action)
                .putExtra(NONCE,nonce(original[(i+1)%5]));
            assert start(click).finished && Activity.launched.size()==n+1:android.util.Log.events;
            Intent doc=Activity.launched.get(n);
            assert doc.watch==1 && doc.key.startsWith("ms-space-") && AlertDialog.prompts==0;
            AuraMainActivity g=new AuraMainActivity();g.task=60+i;
            var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
            DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,true);
            boolean kept=mode.equals("firstKept");
            var nodes=tabs(g,kept?i:-1,5);
            int messages=android.widget.Toast.errors;
            if(mode.startsWith("firstRetry"))TabChecks.tree(g.window.decor,nodes[0]);
            DualWatch.event(g,1);DualWatch.event(g,2);
            if(mode.startsWith("firstRetry")){
                android.os.Handler.advance(30000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                DualWatch.event(g,3);
                nodes=tabs(g,-1,5);
                assert start(p.target).finished && am.moved.equals(List.of(g.task));
                assert !extra.idle() && Activity.launched.size()==1 && AlertDialog.prompts==0;
                DualWatch.event(g,2);
                android.os.Handler.advance(410);
                if(mode.equals("firstRetryInput")){
                    g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                    android.os.Handler.advance(30000);
                    assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                    assert records.load(host,7,p.target.action)==null;
                    System.out.println("PASS user input cancels automatic retry before selection");return;
                }
                android.os.Handler.advance(950);
                assert nodes[i].clicks==1 && android.view.accessibility.AccessibilityNodeInfo.total==1;
                tabs(g,i,5);
                android.os.Handler.advance(12000);
                assert extra.idle() && records.load(host,7,p.target.action)!=null;
                System.out.println("PASS first pin retries on next tap in original task with no setup dialog");return;
            }
            android.os.Handler.advance(410);
            if(mode.equals("firstRevoke"))p.target.putExtra(NONCE,java.util.UUID.randomUUID().toString());
            if(mode.equals("firstMissing"))tabs(g,-1,2);
            android.os.Handler.advance(950);
            if(mode.equals("firstRevoke") || mode.equals("firstMissing")){
                android.os.Handler.advance(33000);
                assert android.view.accessibility.AccessibilityNodeInfo.total==0;
                assert records.load(host,7,p.target.action)==null && extra.idle();
                DualWatch.event(g,3);
                var fixed=MusePins.INSTANCE.repairOne(host,7,p,()->true);
                if(mode.equals("firstMissing")){
                    assert fixed==MusePins.Result.RETRY:fixed;
                    assert MusePins.INSTANCE.repairOne(host,7,p,()->true)==MusePins.Result.CHECKED;
                    assert Activity.launched.size()==n+1 && am.moved.isEmpty();
                    assert start(p.target).finished && Activity.launched.size()==n+2;
                    assert Activity.launched.get(n+1).watch==1 && AlertDialog.prompts==0;
                    System.out.println("PASS failed first launch rearmed once, fresh protected document on next tap");
                }else assert fixed==MusePins.Result.ADD:fixed;
                System.out.println("PASS selection aborted before commit "+mode);
                return;
            }
            for(int k=0;k<5;k++)assert nodes[k].clicks==((k==i&&!kept)?1:0):android.util.Log.events;
            assert records.load(host,7,p.target.action)==null;
            tabs(g,i,5);
            if(mode.equals("firstTakeover")){
                android.os.Handler.advance(1700);
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                android.os.Handler.advance(12000);
                assert android.widget.Toast.errors==messages;
                assert extra.idle() && records.load(host,7,p.target.action)==null && grant.valid(host);
                DualWatch.event(g,3);
                assert start(p.target).finished && AlertDialog.prompts==0 && am.moved.equals(List.of(g.task));
                DualWatch.event(g,2);
                android.os.Handler.advance(1100);
                assert android.view.accessibility.AccessibilityNodeInfo.total==1;
                assert records.load(host,7,p.target.action)==null;
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
                android.os.Handler.advance(11000);
                assert extra.idle() && android.widget.Toast.errors==messages;
                assert records.load(host,7,p.target.action)==null;
                System.out.println("PASS interaction on selected page leaves original proof, no error, no enrollment or second selection");return;
            }
            android.os.Handler.advance(12000);
            assert extra.idle() && records.load(host,7,p.target.action)!=null:android.util.Log.events;
            assert !grant.valid(host);
            DualWatch.event(g,3);
            assert start(p.target).finished && am.moved.get(n)==g.task;
            DualWatch.event(g,2);DualWatch.event(g,3);
        }
        assert AlertDialog.prompts==0 && Activity.launched.size()==5 && pins.requests==0;
        assert android.util.Log.events.stream().noneMatch(e->e.contains("tab-") ||
                e.contains("CaSe") || e.contains("Same title"));
        System.out.println("PASS first D/C/A/E/B and warm return without setup, incoming nonce ignored "+mode);
    }

    // The chat/feed/ideas/goals controls do not count as Space markers.
    // Simulate only the launcher-side manager being reclaimed. The service
    // and the guest task still exist and must both agree to a new observer.
    static void dropManager(ShortcutInfo p, android.os.Binder old)throws Exception {
        Field f=SpaceSessions.class.getDeclaredField("sessions");f.setAccessible(true);
        old.responding=false;
        assert ((Map<?,?>)f.get(null)).remove(p.target.action)!=null;
        Field recent=SpaceSessions.class.getDeclaredField("recent");recent.setAccessible(true);
        recent.set(null,null);
        assert top.niunaijun.blackbox.DualRelay.read(2,7,p.target.action)!=null;
    }

    static void rejoin(String mode)throws Exception{
        MarkChecks.setup();
        var source=new AuraMainActivity();source.task=19;
        DualWatch.event(source,2);
        boolean multi=mode.equals("rejoinReorder");
        boolean flip=mode.startsWith("rejoinFlip");
        boolean cardTest=mode.startsWith("rejoinCard");
        int count=multi || ((flip || cardTest) && !mode.endsWith("Single")) ? 3:1;
        tabs(source,0,count);
        var pin=publish(0);
        DualWatch.paused(source);
        assert first(pin)!=null && start(pin.target).finished && AlertDialog.prompts==0;
        var doc=Activity.launched.get(0);
        var g=new AuraMainActivity();g.task=66;
        var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
        var observer=(android.os.Binder)BlackBoxCore.observer;
        DualWatch.attach(g.task,observer,doc.key,true);
        boolean saved=mode.equals("rejoinSaved") || flip || cardTest;
        tabs(g,saved?0:-1,count);
        DualWatch.event(g,1);DualWatch.event(g,2);
        if(saved)android.os.Handler.advance(12000);
        boolean parked=mode.equals("rejoinFlipParked");
        if(parked){
            assert g.backs.pending!=null;
            g.backs.pending.onBackInvoked();
            assert g.parked==1 && g.backs.pending==null;
        }
        DualWatch.event(g,3);
        assert extra.idle() && (records.load(host,7,pin.target.action)!=null)==saved;
        if(!saved)assert first(pin)!=null;
        if(mode.startsWith("rejoinFlipTracked")) DualWatch.event(g,DualWatch.LOST);
        if(!mode.endsWith("Local"))dropManager(pin,observer);
        if(flip || cardTest)android.os.Handler.advance(14400000);
        boolean selected=mode.equals("rejoinSelected");
        boolean other=mode.equals("rejoinOther");
        var nodes=tabs(g,selected?0:other?1:-1,other?2:count);
        if(multi)TabChecks.tree(g.window.decor,nodes[2],nodes[0],nodes[1]);
        if(mode.equals("rejoinDecline")){
            records.decline(host,7,pin.target.action);
            assert start(pin.target).finished && AlertDialog.prompts==0 && extra.idle();
            assert am.moved.equals(List.of(g.task));
            DualWatch.event(g,2);android.os.Handler.advance(12000);
            assert android.view.accessibility.AccessibilityNodeInfo.total==0;
            assert records.load(host,7,pin.target.action)==null && !records.undecided(host,7,pin.target.action);
            System.out.println("PASS open-only preference preserved on manager rejoin");return;
        }
        if(mode.equals("rejoinStale")){
            pin.target.putExtra(NONCE,java.util.UUID.randomUUID().toString());
            AlertDialog.cancel=true;
            assert first(pin)==null && start(pin.target).finished && AlertDialog.prompts==1;
            assert am.moved.isEmpty() && extra.idle() && records.undecided(host,7,pin.target.action);
            System.out.println("PASS stale pin cannot silently enroll or select after manager loss");return;
        }
        if(mode.equals("rejoinChanged") || mode.equals("rejoinChangedAgain")){
            Runnable changed=()->pin.target.putExtra(NONCE,java.util.UUID.randomUUID().toString());
            android.os.Messenger.atCheck=mode.equals("rejoinChanged")?changed:()->android.os.Messenger.atCheck=changed;
            assert start(pin.target).finished && AlertDialog.prompts==0;
            assert android.os.Messenger.atCheck==null && first(pin)==null;
            assert am.moved.isEmpty() && extra.idle() && records.undecided(host,7,pin.target.action);
            System.out.println("PASS changed authorization stops handoff "+mode);return;
        }
        if(cardTest){
            boolean extraPage=mode.contains("Stack");
            if(extraPage)card.info.numActivities++; else am.tasks.remove(card);
            if(mode.contains("Brief")){
                am.onRead=new Runnable(){int reads;
                    public void run(){if(++reads==2){
                        am.onRead=null;
                        if(extraPage)card.info.numActivities--;else am.tasks.add(card);
                    }}
                };
            }else{
                boolean ended=mode.contains("Finish");
                if(ended || mode.contains("Lost")){
                    observer.live=false;
                    if(ended)g.finish();
                    DualWatch.event(g,4);
                }
                if(mode.contains("Reappear"))android.os.Messenger.atCheck=()->am.tasks.add(card);
                if(mode.contains("Revoke"))android.os.Messenger.atCheck=()->pin.enabled=false;
                if(mode.contains("Reuse")){
                    var conflict=am.new AppTask();conflict.info.taskId=g.task;conflict.info.baseIntent=new Intent("other");
                    am.tasks.add(conflict);
                }
                assert start(pin.target).finished && am.moved.isEmpty() && AlertDialog.prompts==0;
                assert card.removals==0;
                if(ended && mode.equals("rejoinCardFinish")){
                    assert Activity.launched.size()==2:android.util.Log.events;
                    Intent fresh=Activity.launched.get(1);
                    assert !doc.key.equals(fresh.key) && fresh.watch==1;
                    var next=new AuraMainActivity();next.task=77;
                    var nc=am.new AppTask();nc.info.taskId=77;nc.info.baseIntent=fresh;am.tasks.add(nc);
                    DualWatch.attach(77,BlackBoxCore.observer,fresh.key,true);
                    var row=tabs(next,-1,count);
                    DualWatch.event(next,1);DualWatch.event(next,2);android.os.Handler.advance(1200);
                    assert row[0].clicks==1:android.util.Log.events;
                    tabs(next,0,count);android.os.Handler.advance(12000);
                    assert extra.idle() && records.load(host,7,pin.target.action)!=null;
                }else assert Activity.launched.size()==1 && extra.idle();
                System.out.println("PASS task departure checks "+mode);return;
            }
        }
        if(flip){android.util.Log.timeline.clear();nodes=tabs(g,0,count);}
        if(mode.equals("rejoinMismatch"))card.info.taskId++;
        assert start(pin.target).finished;
        assert AlertDialog.prompts==0:"unexpected Remember prompt, count="+AlertDialog.prompts;
        assert Activity.launched.size()==1;
        if(mode.equals("rejoinMismatch")){
            assert am.moved.isEmpty() && extra.idle();
            System.out.println("PASS refuse recycled task on manager rejoin");return;
        }
        assert am.moved.equals(List.of(g.task)) && !extra.idle():android.util.Log.events;
        if(mode.equals("rejoinLate"))android.os.Handler.advance(3600);
        DualWatch.event(g,2);
        if(flip){
            android.os.Handler.advance(165);
            if(parked)assert g.backs.pending!=null;
            nodes=tabs(g,mode.endsWith("Other")?1:-1,count);
            android.os.Handler.advance(165);
            if(parked)assert g.backs.pending==null;
            if(mode.endsWith("Input"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
            if(mode.endsWith("Revoke"))pin.enabled=false;
            if(mode.endsWith("Again"))tabs(g,0,count);
            if(mode.endsWith("Changed"))TabChecks.tree(g.window.decor,nodes[1],nodes[0],nodes[2]);
            if(mode.endsWith("Other") || mode.endsWith("Input") || mode.endsWith("Revoke") ||
                mode.endsWith("Again") || mode.endsWith("Changed")){
                android.os.Handler.advance(30000);
                assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
                System.out.println("PASS interrupted warm check "+mode);return;
            }
            android.os.Handler.advance(300);
            assert android.view.accessibility.AccessibilityNodeInfo.total==0;
            assert android.util.Log.timeline.toString().contains("event=warm_recheck "):android.util.Log.timeline;
        }
        if(mode.equals("rejoinInput"))g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
        if(mode.equals("rejoinRevoke"))pin.enabled=false;
        if(other || mode.equals("rejoinInput") || mode.equals("rejoinLate") || mode.equals("rejoinRevoke")){
            android.os.Handler.advance(40000);
            assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
            assert records.load(host,7,pin.target.action)==null;
            System.out.println("PASS no selection or enrollment "+mode);return;
        }
        android.os.Handler.advance(1350);
        assert nodes[0].clicks==(selected?0:1):android.util.Log.events;
        if(multi){
            nodes=tabs(g,0,3);
            TabChecks.tree(g.window.decor,nodes[2],nodes[0],nodes[1]);
        } else if(!selected)tabs(g,0,count);
        android.os.Handler.advance(12000);
        assert extra.idle() && records.load(host,7,pin.target.action)!=null;
        if(parked)assert g.backs.pending!=null;
        DualWatch.event(g,3);
        assert start(pin.target).finished && AlertDialog.prompts==0;
        DualWatch.event(g,2);android.os.Handler.advance(12000);
        assert extra.idle() && am.moved.equals(List.of(66,66)) && Activity.launched.size()==1;
        assert android.view.accessibility.AccessibilityNodeInfo.total==(selected?0:1);
        System.out.println("PASS rejoin and reuse original guest without confirmation "+mode);
    }

    static void single(String mode)throws Exception{
        MarkChecks.setup();
        var source=new AuraMainActivity();source.task=19;
        boolean manual=mode.equals("singleManual");
        boolean boot=mode.startsWith("singleBoot");
        boolean pair=mode.equals("singlePartial");
        boolean kept=mode.equals("singleKept");
        boolean wrong=mode.equals("singleWrong");
        boolean grew=mode.equals("singleGrew");
        boolean other=mode.equals("singleOther");
        if(!manual&&!boot){
            DualWatch.event(source,2);
            tabs(source,-1,1);
            assert nonce(request(0,false))==null;
            tabs(source,0,1)[0].resource=null;
            assert nonce(request(0,false))==null;
            TabChecks.tree(source.window.decor,MarkChecks.page());
            assert nonce(request(0,false))==null;
            if(pair)tabs(source,0,2);
            else TabChecks.tree(source.window.decor,MarkChecks.page(),MarkChecks.item(tags[0],true));
            assert nonce(request(0,true))==null;
        }
        if(boot)android.provider.Settings.Global.count++;
        var p=publish(0);
        if(!boot&&!manual){
            assert nonce(p)!=null && first(p)!=null;
            assert nonce(p).equals(nonce(request(0,true)));
            DualWatch.paused(source);
        }else if(boot)assert records.load(host,7,p.target.action).valid(host);
        assert start(p.target).finished && Activity.launched.size()==1;
        var doc=Activity.launched.get(0);
        assert AlertDialog.prompts==0 && (doc.watch==1)==!manual;
        var g=new AuraMainActivity();g.task=boot?68:67;
        var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
        DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,!manual);
        var wanted=MarkChecks.item(tags[0],kept||manual);
        var second=MarkChecks.item(tags[1],other);
        if(grew||other)TabChecks.tree(g.window.decor,second,wanted);
        else if(wrong)TabChecks.tree(g.window.decor,second);
        else if(kept||manual)TabChecks.tree(g.window.decor,MarkChecks.page(),wanted);
        else TabChecks.tree(g.window.decor,wanted);
        boolean layout=mode.equals("singleBootLayout"),refused=mode.equals("singleBootRefused");
        g.window.decor.inLayout=layout;
        wanted.refuseTag=refused;
        DualWatch.event(g,1);DualWatch.event(g,2);
        if(layout||refused){
            android.os.Handler.advance(40000);
            assert wanted.clicks==0 && second.clicks==0 && Activity.launched.size()==1;
            assert records.load(host,7,p.target.action).valid(host);
            if(refused)assert wanted.tagReads>0 && wanted.plainReads==0;
            assert extra.idle() && android.view.accessibility.AccessibilityNodeInfo.total==0;
            System.out.println("PASS retain original proof without selection "+mode);
            return;
        }
        if(manual){
            DualWatch.event(g,3);
            assert start(p.target).finished && AlertDialog.prompts==1;
            DualWatch.event(g,2);android.os.Handler.advance(3000);
            assert extra.idle() && records.load(host,7,p.target.action)!=null;
            DualWatch.event(g,3);
            assert start(p.target).finished && AlertDialog.prompts==1;
            assert android.view.accessibility.AccessibilityNodeInfo.total==0;
            System.out.println("PASS legacy single-Space confirmation succeeds once, no repeat dialog");return;
        }
        if(wrong||other||pair){
            android.os.Handler.advance(40000);
            assert extra.idle() && records.load(host,7,p.target.action)==null;
            assert android.view.accessibility.AccessibilityNodeInfo.total==0;
            System.out.println("PASS refuse wrong target, other selection or missing original peer "+mode);return;
        }
        android.os.Handler.advance(1300);
        assert wanted.clicks==(kept?0:1) && second.clicks==0:android.util.Log.events;
        if(boot) assert wanted.plainReads==0 && wanted.tagReads>0:wanted.plainReads+"/"+wanted.tagReads;
        if(mode.equals("singleGuestDeath") || mode.equals("singleBootDeath")){
            Field map=SpaceSessions.class.getDeclaredField("sessions");map.setAccessible(true);
            Object session=((Map<?,?>)map.get(null)).get(p.target.action);
            Field st=session.getClass().getDeclaredField("state");st.setAccessible(true);
            DualState state=(DualState)st.get(session);
            android.os.Binder endpoint=(android.os.Binder)state.instance;
            var signal=endpoint.watch;
            assert signal!=null && !extra.idle();
            endpoint.live=false;
            signal.binderDied();signal.binderDied();
            android.os.Handler.advance(5);
            assert extra.idle() && extra.recentChecks().contains("guest_died"):extra.recentChecks();
            assert !((Map<?,?>)map.get(null)).containsKey(p.target.action);
            assert endpoint.watch==null && (records.load(host,7,p.target.action)!=null)==boot;
            signal.binderDied();android.os.Handler.advance(65000);
            assert !extra.recentChecks().contains("reply_timeout"):extra.recentChecks();
            assert Activity.launched.size()==1 && wanted.clicks==1 && card.removals==0;
            if(boot){
                assert records.load(host,7,p.target.action).valid(host);
                assert start(p.target).finished && Activity.launched.size()==2:extra.recentChecks();
                assert !doc.key.equals(Activity.launched.get(1).key);
                signal.binderDied(); android.os.Handler.advance(10);
                assert !extra.idle() && card.removals==0;
                System.out.println("PASS saved launch death retains proof, fresh tap creates new task, late callback ignored");
            }else System.out.println("PASS end pending commit on exact guest death, no replay or stale timeout");
            return;
        }
        if(!kept){
            if(grew)TabChecks.tree(g.window.decor,second,MarkChecks.item(tags[0],true));
            else TabChecks.tree(g.window.decor,MarkChecks.page(),MarkChecks.item(tags[0],true));
        }
        if(mode.startsWith("singleBootHandoff")){
            String kind=mode.substring("singleBootHandoff".length());
            android.os.Handler.advance(1200);
            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
            assert extra.idle() && extra.reportForHelp().contains("target_seen_before_input");
            DualWatch.event(g,DualWatch.STOPPED);
            if(!kind.equals("Clean"))DualWatch.event(g,DualWatch.LOST);
            android.os.Handler.advance(94*60*1000);
            dropManager(p,(android.os.Binder)BlackBoxCore.observer);
            boolean warm=kind.equals("Warm");
            if(!warm)assert am.tasks.remove(card);
            if(!warm && !kind.equals("Live")){
                g.task=-1;g.dead=true;DualWatch.destroyed(g);
            }
            switch(kind){
                case "Tag" -> BlackBoxCore.relayFault=7;
                case "Document" -> BlackBoxCore.relayFault=8;
                case "Endpoint" -> BlackBoxCore.relayFault=9;
                case "Life" -> BlackBoxCore.relayFault=10;
                case "Boot" -> android.provider.Settings.Global.count++;
                case "Revoke" -> p.enabled=false;
                case "Clean","Lost","Warm","Live" -> {}
                default -> throw new AssertionError(kind);
            }
            assert start(p.target).finished;
            String report=extra.reportForHelp();
            if(kind.equals("Clean") || kind.equals("Lost")){
                assert report.contains("handoff_checked") && report.contains("exit_proved"):report;
                assert am.moved.isEmpty() && Activity.launched.size()==2:report;
                var next=Activity.launched.get(1);
                assert !doc.key.equals(next.key) && next.watch==1;
                var fresh=new AuraMainActivity();fresh.task=69;
                var newCard=am.new AppTask();newCard.info.taskId=69;newCard.info.baseIntent=next;am.tasks.add(newCard);
                DualWatch.attach(69,BlackBoxCore.observer,next.key,true);
                TabChecks.tree(fresh.window.decor,MarkChecks.page(),MarkChecks.item(tags[0],true));
                DualWatch.event(fresh,1);DualWatch.event(fresh,2);
                android.os.Handler.advance(12500);
                assert extra.recentChecks().contains("verified") && !extra.recentChecks().contains("unverified"):extra.recentChecks();
            }else if(warm){
                assert am.moved.equals(List.of(g.task)) && Activity.launched.size()==1:report;
                DualWatch.event(g,2);android.os.Handler.advance(12500);
                assert extra.recentChecks().contains("verified"):extra.recentChecks();
            }else{
                assert am.moved.isEmpty() && Activity.launched.size()==1:report;
                if(kind.equals("Live")){
                    assert report.contains("owner_interrupted") && !report.contains("record_mismatch"):report;
                    android.os.Handler.advance(11300);
                    assert start(p.target).finished && am.moved.isEmpty() && Activity.launched.size()==1;
                }
            }
            assert card.removals==0 && AlertDialog.prompts==0;
            System.out.println("PASS single Space after manager restart "+kind);return;
        }
        android.os.Handler.advance(12000);
        assert extra.idle() && records.load(host,7,p.target.action)!=null:android.util.Log.events;
        if(mode.startsWith("singleLab")){
            assert g.backs.pending!=null;
            g.backs.pending.onBackInvoked();
            assert g.parked==1;
            DualWatch.paused(g);DualWatch.event(g,3);
            android.os.Handler.advance(295);
            assert start(p.target).finished && am.moved.equals(List.of(g.task));
            var current=MarkChecks.item(tags[0],false);
            boolean chat=mode.contains("Chat");
            if(chat)TabChecks.tree(g.window.decor,current);
            android.os.Messenger.beginDelay=25;
            boolean onFocus=mode.contains("OnFocus");
            if(onFocus || mode.endsWith("Delayed") || mode.endsWith("Expiry"))g.window.decor.focus(false);
            DualWatch.event(g,2);
            if(mode.contains("Early"))g.window.setCallback(g.window.base);
            DualWatch.afterResume(g);
            var foreign=new android.view.Window.Callback(){};
            if(onFocus)android.os.Handler.advance(10);
            if(mode.contains("Input"))g.window.callback.dispatchKeyEvent(new android.view.KeyEvent());
            if(mode.contains("FocusLoss"))g.window.callback.onWindowFocusChanged(false);
            if(mode.contains("Foreign"))g.window.setCallback(foreign);
            else if(mode.contains("Late"))g.window.setCallback(g.window.base);
            if(onFocus){
                g.window.decor.focus(true);
                assert g.window.decor.getViewTreeObserver().listener==null;
            }
            if(mode.endsWith("Delayed")){
                android.os.Handler.advance(120);
                assert g.backs.pending==null;
                g.window.decor.focus(true);
            }
            android.os.Handler.advance(1200);
            if(mode.contains("ForeignRobot")){
                assert g.window.getCallback()==foreign && current.clicks==0;
                assert extra.recentChecks().endsWith("callback_changed"):extra.recentChecks();
                if(mode.endsWith("Expiry")){
                    g.window.decor.focus(true);
                    android.os.Handler.advance(800);
                    assert g.backs.pending==null && g.parked==1;
                }else{
                    assert g.backs.pending!=null;
                    var gesture=g.backs.pending;
                    if(mode.endsWith("Redraw") || mode.endsWith("PageChange")){
                        int taps=android.view.accessibility.AccessibilityNodeInfo.total;
                        for(int pass=0;pass<2;pass++){
                            var item=MarkChecks.item(tags[0],true);
                            TabChecks.tree(g.window.decor,MarkChecks.page(),item);
                            android.os.Handler.advance(1100);
                            assert gesture==g.backs.pending && item.clicks==0;
                            assert android.view.accessibility.AccessibilityNodeInfo.total==taps;
                        }
                        if(mode.endsWith("PageChange"))
                            TabChecks.tree(g.window.decor,MarkChecks.item(tags[0],false));
                    }
                    if(mode.endsWith("Blur"))g.window.decor.focus(false);
                    gesture.onBackInvoked();
                    gesture.onBackInvoked(); // a stale delivery cannot reopen or click the page
                    boolean changed=mode.endsWith("PageChange");
                    assert g.parked==((mode.endsWith("Blur")||changed)?1:2) && g.backs.pending==null;
                    assert g.nativeBack==(changed?1:0);
                }
                assert g.window.getCallback()==foreign && card.removals==0 && Activity.launched.size()==1;
                System.out.println("PASS robot Back with replaced callback "+mode);return;
            }
            if(current.clicks==1)TabChecks.tree(g.window.decor,MarkChecks.page(),MarkChecks.item(tags[0],true));
            android.os.Handler.advance(9000);
            boolean blocked=mode.contains("Foreign")||mode.contains("Input")||mode.contains("FocusLoss");
            assert current.clicks==((chat&&!blocked)?1:0):extra.recentChecks();
            if(mode.contains("Foreign"))assert g.window.callback==foreign;
            assert (g.backs.pending!=null)==!blocked:extra.recentChecks();
            if(!blocked){
                g.backs.pending.onBackInvoked();
                assert g.parked==2 && g.backs.pending==null;
            }
            assert card.removals==0 && Activity.launched.size()==1;
            System.out.println("PASS robot re-open "+mode);return;
        }
        if(mode.startsWith("singleEdge")){
            var back=g.backs.pending;
            assert back!=null;
            boolean scroll=mode.endsWith("Scroll") || mode.endsWith("Axis");
            boolean lost=mode.endsWith("Tap") || mode.endsWith("Reverse") || mode.endsWith("Axis");
            for(int pass=0;pass<(lost?1:2);pass++){
                var cb=g.window.getCallback();
                var down=new android.view.MotionEvent(0);
                if(!scroll)down.edges=android.view.MotionEvent.EDGE_LEFT;
                cb.dispatchTouchEvent(down);
                if(!mode.endsWith("Tap"))cb.dispatchTouchEvent(new android.view.MotionEvent(2,
                        scroll?2:mode.endsWith("Reverse")?90:-90,scroll?110:1,30));
                if(scroll)cb.dispatchTouchEvent(new android.view.MotionEvent(2,
                        mode.endsWith("Axis")?200:4,1,45));
                cb.dispatchTouchEvent(new android.view.MotionEvent(1));
                assert (g.backs.pending!=null)==!lost;
                assert g.parked==0;
            }
            if(mode.endsWith("Drift"))TabChecks.tree(g.window.decor,MarkChecks.item(tags[0],false));
            back.onBackInvoked();
            back.onBackInvoked();
            assert g.parked==(!lost && !mode.endsWith("Drift")?1:0) && g.backs.pending==null;
            assert card.removals==0 && Activity.launched.size()==1;
            System.out.println("PASS edge follow-up and stale Back "+mode);return;
        }
        if(mode.equals("singleScroll")){
            for(int pass=0;pass<3;pass++){
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(2,2,80,32));
                g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(1));
            }
            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(0));
            g.window.callback.dispatchTouchEvent(new android.view.MotionEvent(3));
            assert g.window.forwarded==11;
        }
        assert g.backs.pending!=null;
        g.backs.pending.onBackInvoked();
        assert g.parked==1 && g.nativeBack==0;
        DualWatch.event(g,3);
        if(mode.startsWith("singleIdle")){
            android.os.Handler.advance(3*3600*1000);
            DualWatch.event(g,DualWatch.LOST);
            assert extra.recentChecks().contains("tracking_paused"):extra.recentChecks();
            if(mode.endsWith("Repeat")){
                DualWatch.event(g,DualWatch.LOST);
                DualWatch.event(g,DualWatch.RESUMED);
                DualWatch.event(g,DualWatch.STOPPED);
                android.os.Handler.advance(7*60*1000);
            }else if(mode.endsWith("Reject")){
                android.os.Messenger.negative=true;
                assert start(p.target).finished && am.moved.isEmpty() && Activity.launched.size()==1;
                android.os.Messenger.negative=false;
                android.os.Handler.advance(7*60*1000);
            }else if(!mode.endsWith("Recover")){
                switch(mode){
                    case "singleIdleDestroy":DualWatch.destroyed(g);break;
                    case "singleIdleReplace":var otherRoot=new AuraMainActivity();otherRoot.task=g.task;
                        DualWatch.event(otherRoot,DualWatch.CREATED);break;
                    case "singleIdleStarting":DualWatch.starting(g);break;
                    case "singleIdleDead":g.dead=true;break;
                    case "singleIdleRoot":g.root=false;break;
                    case "singleIdleStack":card.info.numActivities=2;break;
                    case "singleIdleKey":doc.key="different";break;
                    case "singleIdleRevoke":android.os.Messenger.atCheck=()->p.enabled=false;break;
                    case "singleIdleRace":android.os.Messenger.atCheck=()->card.info.numActivities=2;break;
                    case "singleIdleLife":android.os.Messenger.wrongLife=true;break;
                    case "singleIdleReset":extra.reset(host,7,p.target.action);break;
                    default:throw new AssertionError(mode);
                }
                assert start(p.target).finished && am.moved.isEmpty() && Activity.launched.size()==1:android.util.Log.events;
                assert extra.idle() && card.removals==0 && AlertDialog.prompts==0;
                System.out.println("PASS no movement or replacement "+mode);return;
            }
        }
        assert start(p.target).finished && am.moved.equals(List.of(g.task));
        DualWatch.event(g,2);android.os.Handler.advance(12000);
        assert android.view.accessibility.AccessibilityNodeInfo.total==(kept?0:1);
        assert AlertDialog.prompts==0 && Activity.launched.size()==1 && extra.idle();
        if(mode.startsWith("singleIdle")){
            assert extra.recentChecks().contains("tracking_rechecked") && extra.recentChecks().endsWith("verified"):extra.recentChecks();
            assert card.removals==0;
        }
        System.out.println("PASS single target, no setup, Back and warm restore "+mode);
    }

    static void repin()throws Exception{
        MarkChecks.setup();
        var old=publish(0);
        assert start(old.target).finished && AlertDialog.prompts==0;
        var doc=Activity.launched.get(0);
        var g=new AuraMainActivity();g.task=41;
        var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
        DualWatch.attach(g.task,BlackBoxCore.observer,doc.key);
        var nodes=tabs(g,-1,1);
        DualWatch.event(g,1);DualWatch.event(g,2);DualWatch.event(g,3);
        pins.saved.remove(old.id);
        var src=new AuraMainActivity();src.task=23;DualWatch.event(src,2);
        tabs(src,0,1);
        var fresh=publish(0);
        DualWatch.paused(src);
        assert old.target.action.equals(fresh.target.action) && first(fresh)!=null;
        assert start(fresh.target).finished && AlertDialog.prompts==0:"stale setup prompts="+AlertDialog.prompts;
        assert Activity.launched.size()==1 && am.moved.equals(List.of(41));
        DualWatch.event(g,2);android.os.Handler.advance(1350);
        assert nodes[0].clicks==1:android.util.Log.events;
        tabs(g,0,1);android.os.Handler.advance(12000);
        assert extra.idle() && records.load(host,7,fresh.target.action)!=null;
        System.out.println("PASS replace unverified pin with live chat task, use new first proof without setup");
    }

    // A legacy A/B pair in one profile must neither block nor supply a
    // document in another profile. Reuse IDs, titles, URIs and tab names.
    // Three Spaces in one profile plus a single Space in a second profile.
    // Swipe away all four, reopen, then remove only the fourth and reverse.
    static void removalRound() throws Exception {
        MarkChecks.setup();
        var icons=new ShortcutInfo[4];
        var roots=new AuraMainActivity[4];
        int[] slots={0,1,0,2};
        for(int i=0;i<4;i++){
            BActivityThread.user=i==2?7:8;
            var src=new AuraMainActivity();src.task=31+i;DualWatch.event(src,2);
            tabs(src,slots[i],i==2?1:3);
            var icon=icons[i]=request(slots[i],false);
            pins.saved.put(icon.id,icon);DualWatch.paused(src);
        }
        assert pins.saved.size()==4;
        int id=92;
        for(int round=0;round<3;round++){
            if(round>0){
                for(int i=3;i>=(round==1?0:3);i--){
                    BActivityThread.user=i==2?7:8;
                    var root=roots[i];
                    int old=root.task;
                    am.tasks.removeIf(card->card.info.taskId==old);
                    root.dead=true;
                    if((i&1)==0 || round==2)root.task=-1;
                    DualWatch.destroyed(root);roots[i]=null;
                }
            }
            for(int i:round==2?new int[]{3,2,1,0}:new int[]{0,1,2,3}){
                int user=BActivityThread.user=i==2?7:8;
                int n=Activity.launched.size(),target=slots[i],count=i==2?1:3;
                assert start(icons[i].target).finished && AlertDialog.prompts==0;
                if(roots[i]!=null){
                    assert n==Activity.launched.size() && am.moved.get(am.moved.size()-1)==roots[i].task;
                    DualWatch.event(roots[i],2);
                }else{
                    assert Activity.launched.size()==n+1:round+"/"+i+" "+extra.recentChecks();
                    var doc=Activity.launched.get(n);
                    var root=roots[i]=new AuraMainActivity();root.task=id++;
                    var card=am.new AppTask();card.info.taskId=root.task;card.info.baseIntent=doc;am.tasks.add(card);
                    DualWatch.attach(root.task,BlackBoxCore.observer,doc.key,true);
                    var nodes=tabs(root,-1,count);
                    DualWatch.event(root,1);DualWatch.event(root,2);android.os.Handler.advance(1350);
                    for(int k=0;k<count;k++)assert nodes[k].clicks==(target==k?1:0):extra.recentChecks();
                    tabs(root,target,count);
                }
                android.os.Handler.advance(12000);
                assert extra.idle() && records.load(host,user,icons[i].target.action)!=null;
                DualWatch.event(roots[i],3);
            }
        }
        assert am.moved.size()==3 && Activity.launched.size()==9 && android.view.accessibility.AccessibilityNodeInfo.total==9;
        System.out.println("PASS remove four cards, reopen 3+1 Spaces, remove last again and reverse order");
    }

    static void forgetHost()throws Exception{
        for(String key:new String[]{"sessions","exits","recent","events"}){
            Field f=SpaceSessions.class.getDeclaredField(key);f.setAccessible(true);
            if(key.equals("recent")) f.set(null,null);
            else if(key.equals("events")) ((java.util.ArrayDeque<?>)f.get(null)).clear();
            else ((Map<?,?>)f.get(null)).clear();
        }
    }

    // Exercise all four possible last cards, every removal order and
    // both users. Only the original guest may attest the old instance.
    static void orderMatrix() throws Exception {
        MarkChecks.setup();
        var icons=new ShortcutInfo[4];
        int[] slots={0,1,0,2};
        for(int i=0;i<4;i++){
            BActivityThread.user=i==2?7:8;
            var src=new AuraMainActivity();src.task=41+i;DualWatch.event(src,2);
            tabs(src,slots[i],i==2?1:3);
            var icon=icons[i]=request(slots[i],false);
            pins.saved.put(icon.id,icon);DualWatch.paused(src);
        }
        var orders=new ArrayList<int[]>();
        for(int a=0;a<4;a++)for(int b=0;b<4;b++)for(int c=0;c<4;c++)for(int d=0;d<4;d++){
            if(java.util.stream.IntStream.of(a,b,c,d).distinct().count()==4)orders.add(new int[]{a,b,c,d});
        }
        assert orders.size()==24;
        var guests=new AuraMainActivity[4];var observers=new android.os.Binder[4];
        int taskId=400;
        for(int pass=0;pass<=24;pass++){
            if(pass>0){
                for(int j:orders.get(pass-1)){
                    BActivityThread.user=j==2?7:8;
                    var old=guests[j];int id=old.task;
                    am.tasks.removeIf(card->card.info.taskId==id);
                    old.dead=true;
                    if((pass+j)%3!=0)old.task=-1;
                    if((pass+j)%3!=1)DualWatch.destroyed(old);
                }
                if(pass%2==0){
                    for(var observer:observers)observer.responding=false;
                    forgetHost();
                }
                if(pass%6==0)android.os.Handler.advance(4*3600*1000);
            }
            for(int i:orders.get((pass*7)%24)){
                int user=BActivityThread.user=i==2?7:8;
                int target=slots[i],count=i==2?1:3;
                int before=Activity.launched.size();
                assert start(icons[i].target).finished && Activity.launched.size()==before+1:
                    pass+"/"+i+" "+extra.recentChecks();
                assert AlertDialog.prompts==0 && am.moved.isEmpty();
                var doc=Activity.launched.get(before);
                var guest=guests[i]=new AuraMainActivity();guest.task=taskId++;
                var card=am.new AppTask();card.info.taskId=guest.task;card.info.baseIntent=doc;am.tasks.add(card);
                observers[i]=(android.os.Binder)BlackBoxCore.observer;
                DualWatch.attach(guest.task,BlackBoxCore.observer,doc.key,true);
                var row=tabs(guest,-1,count);
                DualWatch.event(guest,1);DualWatch.event(guest,2);android.os.Handler.advance(1350);
                for(int k=0;k<count;k++)assert row[k].clicks==(k==target?1:0):pass+"/"+i+" "+extra.recentChecks();
                tabs(guest,target,count);android.os.Handler.advance(12000);
                assert extra.idle() && records.load(host,user,icons[i].target.action)!=null;
                assert extra.recentChecks().endsWith("verified"):extra.recentChecks();
                DualWatch.event(guest,3);
            }
        }
        assert Activity.launched.size()==100 && android.view.accessibility.AccessibilityNodeInfo.total==100;
        System.out.println("PASS 24 removal permutations, 12 host losses, 100 exact targets, two profiles");
    }

    static void growing(String mode)throws Exception{
        if(mode.equals("growthRemoval")){removalRound();return;}
        if(mode.equals("growthOrders")){orderMatrix();return;}
        MarkChecks.setup();
        boolean boot=mode.equals("growthBoot");
        boolean legacy=!mode.equals("growthClean");
        if(boot)android.provider.Settings.Global.count++;
        if(legacy&&!boot){
            var a=new Pair(0,41);var b=new Pair(1,42);
            a.pin();b.pin();convert(a,false);convert(b,true);
        }
        String prior=legacy?DualLedger.read(host,0).id:null;
        BActivityThread.user=8;
        var icons=new ShortcutInfo[3];
        var guests=new AuraMainActivity[3];
        var source=new AuraMainActivity();source.task=20;
        for(int i=0;i<3;i++){
            if(!boot){
                DualWatch.event(source,2);
                tabs(source,i,i+1);
            }
            var icon=icons[i]=request(i,false);
            pins.saved.put(icon.id,icon);
            if(!boot){
                DualWatch.paused(source);
                assert nonce(icon)!=null && FirstPage.Companion.find(host,8,icon.target.action)!=null:
                        "missing independent profile proof "+i;
            }else assert records.load(host,8,icon.target.action).valid(host);
            assert MusePins.INSTANCE.repairOne(host,8,icon,()->true)==MusePins.Result.CHECKED;
        }
        assert MusePins.INSTANCE.candidates(host,8).size()==3;
        for(int i:new int[]{2,0,1,0,2,1}){
            int n=Activity.launched.size();
            var icon=icons[i];
            assert start(icon.target).finished && AlertDialog.prompts==0;
            if(guests[i]!=null){
                var g=guests[i];
                assert Activity.launched.size()==n && am.moved.get(am.moved.size()-1)==g.task;
                DualWatch.event(g,2);android.os.Handler.advance(12000);DualWatch.event(g,3);
                assert extra.idle();
                continue;
            }
            assert Activity.launched.size()==n+1:android.util.Log.events;
            var doc=Activity.launched.get(n);
            assert doc.watch==1 && doc.key.startsWith("ms-space-");
            var g=guests[i]=new AuraMainActivity();g.task=(boot?91:81)+i;
            var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
            DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,true);
            var nodes=tabs(g,-1,3);
            TabChecks.tree(g.window.decor,nodes[2],nodes[0],nodes[1]);
            DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(1350);
            for(int k=0;k<3;k++)assert nodes[k].clicks==(i==k?1:0);
            nodes=tabs(g,i,3);
            TabChecks.tree(g.window.decor,nodes[2],nodes[0],nodes[1]);
            android.os.Handler.advance(12000);
            assert extra.idle() && records.load(host,8,icon.target.action)!=null;
            DualWatch.event(g,3);
        }
        assert android.view.accessibility.AccessibilityNodeInfo.total==3;
        assert am.moved.size()==3 && AlertDialog.prompts==0;
        if(legacy)assert DualLedger.read(host,0).id.equals(prior) && DualLedger.read(host,1).user==7;
        if(boot){
            assert DualLab.INSTANCE.clearOwned(host,8);
            assert DualLedger.read(host,0).id.equals(prior) && DualLedger.read(host,1).user==7;
        }
        System.out.println("PASS second profile 1 to 2 to 3 Spaces, changed order, exact targets and warm reuse "+mode);
    }

    static void twoProfiles(boolean drop)throws Exception{
        MarkChecks.setup();
        var profiles=new ShortcutInfo[2];
        var pages=new AuraMainActivity[2];
        for(int i=0;i<2;i++){
            BActivityThread.user=7+i;
            var src=new AuraMainActivity();src.task=19+i;DualWatch.event(src,2);
            tabs(src,0,i==0?3:1);
            var pin=profiles[i]=request(0,false); // same shortcut id, URI, title and target tag
            pins.saved.put(pin.id,pin);DualWatch.paused(src);
            assert nonce(pin)!=null && FirstPage.Companion.find(host,7+i,pin.target.action)!=null;
            assert FirstPage.Companion.find(host,8-i,pin.target.action)==null;
        }
        assert pins.saved.size()==2 && !profiles[0].target.action.equals(profiles[1].target.action);
        var temp=nonce(profiles[1]);
        profiles[1].target.putExtra(NONCE,nonce(profiles[0]));
        assert FirstPage.Companion.find(host,8,profiles[1].target.action)==null;
        profiles[1].target.putExtra(NONCE,temp);
        for(int i:new int[]{0,1,0,1}){
            int u=BActivityThread.user=7+i;
            var pin=profiles[i];
            assert start(pin.target).finished;
            if(pages[i]!=null){
                assert am.moved.get(i)==70+i;
                DualWatch.event(pages[i],2);android.os.Handler.advance(12000);
                DualWatch.event(pages[i],3);
                continue;
            }
            var doc=Activity.launched.get(i);
            assert doc.watch==1;
            var g=pages[i]=new AuraMainActivity();g.task=70+i;
            var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
            DualWatch.attach(g.task,BlackBoxCore.observer,doc.key,true);
            int count=i==0?3:1;
            var nodes=tabs(g,-1,count);
            if(drop && i==0){
                TabChecks.tree(g.window.decor,nodes[1]);
                DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(3600);
                android.os.Messenger.dropReports=true;
                DualWatch.paused(g);DualWatch.event(g,3);
                android.os.Messenger.dropReports=false;
                assert !extra.idle();
                continue;
            }
            DualWatch.event(g,1);DualWatch.event(g,2);android.os.Handler.advance(1350);
            assert nodes[0].clicks==1:android.util.Log.events;
            tabs(g,0,count);android.os.Handler.advance(12000);
            assert extra.idle() && records.load(host,u,pin.target.action)!=null;
            DualWatch.event(g,3);
            if(drop){
                assert records.load(host,7,profiles[0].target.action)==null;
                assert extra.recentChecks().contains("superseded");
                assert android.view.accessibility.AccessibilityNodeInfo.total==1 && Activity.launched.size()==2;
                System.out.println("PASS lost first profile cannot block second profile with same URI and label");return;
            }
        }
        assert android.view.accessibility.AccessibilityNodeInfo.total==2;
        assert Activity.launched.size()==2 && AlertDialog.prompts==0 && am.moved.equals(List.of(70,71));
        System.out.println("PASS two virtual users, identical URI/id/title/tag, 3 vs 1 tabs, swapped nonce rejected, independent tasks");
    }

    static void captureLimits()throws Exception{
        MarkChecks.setup();
        var g=new AuraMainActivity();g.task=17;
        tabs(g,1,3);
        assert nonce(request(0,false))==null;
        DualWatch.event(g,2);
        g.window.decor.focus(false);
        assert nonce(request(0,false))==null;
        g.window.decor.focus(true);
        tabs(g,-1,3);
        assert nonce(request(0,false))==null;
        TabChecks.tree(g.window.decor,MarkChecks.item("x",true),MarkChecks.item("y",true));
        assert nonce(request(0,false))==null;
        TabChecks.tree(g.window.decor,MarkChecks.item("x",true),MarkChecks.item("x",false));
        assert nonce(request(0,false))==null;
        tabs(g,1,3)[1].resource=null;
        assert nonce(request(0,false))==null;
        tabs(g,1,3);
        var pending=request(0,false);
        assert nonce(pending)!=null && first(pending)==null;
        DualWatch.paused(g);
        var later=request(0,false);
        assert nonce(later)==null;
        pins.saved.put(later.id,later);
        assert first(later)==null;
        System.out.println("PASS absent/paused/unfocused, chat, duplicate, multi-selected, inconsistent, cancelled pin fall back");
        pins.saved.clear();
        DualWatch.event(g,2);
        var x=request(0,false);pins.saved.put(x.id,x);
        var y=request(1,false);pins.saved.put(y.id,y);
        String old=nonce(y);
        y.target.putExtra(NONCE,nonce(x));
        assert first(y)==null;
        y.target.putExtra(NONCE,old);
        String raw=y.target.getStringExtra("target_intent_uri");
        y.target.putExtra("target_intent_uri",raw+"x");assert first(y)==null;
        y.target.putExtra("target_intent_uri",raw);
        assert first(y)!=null;
        extra.reset(host,7,y.target.action);
        assert first(y)==null && first(x)!=null;
        assert DualLab.INSTANCE.clearOwned(host,8) && first(x)!=null;
        assert DualLab.INSTANCE.clearOwned(host,7) && first(x)==null;
        System.out.println("PASS clear records scoped to selected profile, no cross-user change");
        System.out.println("PASS nonce swap and URI change rejected, individual and profile reset invalidate pending proof");
    }

    static void options()throws Exception{
        MarkChecks.setup();
        var p=publish(0);
        assert start(p.target).finished && AlertDialog.prompts==0;
        var doc=Activity.launched.get(0);
        var g=new AuraMainActivity();g.task=41;
        var card=am.new AppTask();card.info.taskId=g.task;card.info.baseIntent=doc;am.tasks.add(card);
        DualWatch.attach(g.task,BlackBoxCore.observer,doc.key);
        DualWatch.event(g,1);DualWatch.event(g,2);DualWatch.event(g,3);
        String key=p.target.action;
        AlertDialog.cancel=true;
        assert start(p.target).finished && am.moved.isEmpty() && records.undecided(host,7,key);
        AlertDialog.cancel=false;
        AlertDialog.during=()->p.enabled=false;
        assert start(p.target).finished && am.moved.isEmpty() && records.undecided(host,7,key);
        p.enabled=true;
        AlertDialog.during=()->p.label="Changed";
        assert start(p.target).finished && am.moved.isEmpty() && records.undecided(host,7,key);
        p.label="Same title";
        AlertDialog.during=()->card.info.taskId=42;
        assert start(p.target).finished && am.moved.isEmpty() && records.undecided(host,7,key);
        card.info.taskId=41;
        System.out.println("PASS cancel or changed pin, label or task during consent has no side effects");
        AlertDialog.choice=1;
        assert start(p.target).finished && am.moved.size()==1 && extra.idle();
        DualWatch.event(g,2);DualWatch.event(g,3);
        int prompts=AlertDialog.prompts;
        assert MusePins.INSTANCE.repairOne(host,7,p,()->true)==MusePins.Result.CHECKED;
        assert !records.undecided(host,7,key) && records.load(host,7,key)==null;
        assert start(p.target).finished && am.moved.size()==2 && AlertDialog.prompts==prompts;
        DualWatch.event(g,2);DualWatch.event(g,3);
        assert !records.undecided(host,7,key) && records.load(host,7,key)==null;
        var other=publish(1);
        assert records.undecided(host,7,other.target.action);
        records.decline(host,7,other.target.action);
        extra.reset(host,7,key);
        assert records.undecided(host,7,key) && !records.undecided(host,7,other.target.action);
        System.out.println("PASS decline is persistent, scoped to exact icon, individually reversible");
        AlertDialog.choice=0;
        tabs(g,-1,3);
        assert start(p.target).finished && !extra.idle();
        DualWatch.event(g,2);android.os.Handler.advance(2300);DualWatch.event(g,3);
        assert extra.idle() && records.undecided(host,7,key);
        android.os.Handler.advance(4200);
        tabs(g,0,3);
        assert start(p.target).finished && !extra.idle();
        DualWatch.event(g,2);android.os.Handler.advance(2700);DualWatch.event(g,3);
        assert extra.idle() && records.load(host,7,key)!=null;
        assert start(p.target).finished && AlertDialog.prompts==prompts+2;
        DualWatch.event(g,2);DualWatch.event(g,3);
        assert android.view.accessibility.AccessibilityNodeInfo.total==0;
        System.out.println("PASS no target leaves consent unset, next retry survives stale timer, then no further prompt");
        extra.reset(host,7,key);
        assert records.undecided(host,7,key) && records.load(host,7,key)==null;
        assert !records.undecided(host,7,other.target.action);
        System.out.println("PASS per-icon revoke preserves sibling and leaves live page available");
    }

    static void multiple() throws Exception {
        ShortcutInfo[] source=new ShortcutInfo[5];
        AuraMainActivity[] guests=new AuraMainActivity[5];
        android.os.Binder[] observers=new android.os.Binder[5];
        for(int i=0;i<source.length;i++){
            // Seed two classic links using the compatible pre-14 path, then upgrade.
            android.os.Build.VERSION.SDK_INT=i<2?33:35;
            AlertDialog.choice=i<2?0:1;
            ShortcutInfo p=source[i]=publish(i);
            assert start(p.target).finished;
            assert Activity.launched.size()==i+1:android.util.Log.events;
            assert AlertDialog.prompts==Math.max(0,i-2) && pins.requests==0;
            Intent wrapper=Activity.launched.get(i);
            assert wrapper.key.startsWith(i<2?"ms-dual-":"ms-space-");
            assert ((wrapper.flags&Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS)!=0)==(i<2);
            assert top.niunaijun.blackbox.DualAudit.retained(wrapper);
            assert !top.niunaijun.blackbox.DualAudit.canDispatch(wrapper,7,"com.facebook.aura",true,false,true);
            assert top.niunaijun.blackbox.DualAudit.canDispatch(wrapper,7,"com.facebook.aura",true,true,true);
            AuraMainActivity g=guests[i]=new AuraMainActivity();g.task=41+i;
            observers[i]=(android.os.Binder)BlackBoxCore.observer;
            DualWatch.attach(g.task,BlackBoxCore.observer,wrapper.key);
            DualWatch.event(g,1);DualWatch.event(g,2);DualWatch.event(g,3);
            ActivityManager.AppTask task=am.new AppTask();
            task.info.taskId=g.task;task.info.baseIntent=wrapper;am.tasks.add(task);
            assert start(p.target).finished;
            assert am.moved.size()==i+1 && am.moved.get(i)==41+i:am.moved;
            DualWatch.event(g,2);DualWatch.event(g,3);
        }
        assert ColdCards.Companion.scan(host,null,null).getIssue().equals("docs_extra");
        assert AlertDialog.prompts==3 && pins.requests==0 && pins.updates==0;
        System.out.println("PASS five distinct original icons, same label/user, zero slot prompts or extra pins");
        for(int i:new int[]{4,0,2,1,3,4,2,0,1}) {
            int n=am.moved.size();
            assert start(source[i].target).finished;
            assert am.moved.size()==n+1 && am.moved.get(n)==41+i:am.moved;
            DualWatch.event(guests[i],2);DualWatch.event(guests[i],3);
        }
        assert BlackBoxCore.prepares==5 && AlertDialog.prompts==3;
        System.out.println("PASS warm E/A/C/B/D/E/C/A/B switch, no new launches");
        Field f=SpaceSessions.class.getDeclaredField("sessions");f.setAccessible(true);
        Map<?,?> sessions=(Map<?,?>)f.get(null);
        assert sessions.size()==3;
        observers[2].responding=false;
        sessions.remove(source[2].target.action);
        int n=am.moved.size();
        assert start(source[2].target).finished;
        assert am.moved.size()==n+1 && am.moved.get(n)==43 && BlackBoxCore.prepares==5:am.moved;
        DualWatch.event(guests[2],2);DualWatch.event(guests[2],3);
        System.out.println("PASS manager loss reattaches original C using live guest proof");
        n=am.moved.size();
        source[3].enabled=false;
        assert start(source[3].target).finished;
        source[3].enabled=true;
        am.tasks.get(3).info.taskId=41;
        assert start(source[3].target).finished;
        am.tasks.get(3).info.taskId=44;
        assert am.moved.size()==n && BlackBoxCore.prepares==5;
        assert SpaceSessions.INSTANCE.clear(7) && sessions.isEmpty();
        assert start(source[1].target).finished;
        assert am.moved.get(n)==42 && BlackBoxCore.prepares==5;
        DualWatch.event(guests[1],2);DualWatch.event(guests[1],3);
        assert start(source[2].target).finished;
        assert BlackBoxCore.prepares==6 && am.moved.size()==n+1;
        System.out.println("PASS disabled and recycled task rejected, clear extras preserves A/B, C gets a fresh document");
    }

    static void setup()throws Exception{
        android.os.Build.VERSION.SDK_INT=33;
        ShortcutInfo a=publish(0);
        assert start(a.target).finished;
        assert Activity.launched.size()==1 && BlackBoxCore.prepares==1;
        assert DualLedger.read(host,0)==null;
        Intent wrapper=Activity.launched.get(0);
        AuraMainActivity guest=new AuraMainActivity();
        guest.task=41;
        DualWatch.attach(41,BlackBoxCore.observer,wrapper.key);
        DualWatch.event(guest,1);DualWatch.event(guest,2);DualWatch.event(guest,3);
        ActivityManager.AppTask task=am.new AppTask();
        task.info.taskId=41;task.info.baseIntent=wrapper;am.tasks.add(task);
        assert start(a.target).finished;
        assert am.moved.equals(List.of(41)):am.moved;
        assert DualLedger.read(host,0).primary;
        DualWatch.event(guest,2);DualWatch.event(guest,3);
        assert start(a.target).finished && AlertDialog.prompts==0;
        DualWatch.event(guest,2);DualWatch.event(guest,3);
        assert pins.requests==0 && am.moved.equals(List.of(41,41));
        System.out.println("PASS first tap, auto A, Home, automatic binding without another pin or dialog");
        android.os.Build.VERSION.SDK_INT=35;
        Pair b=new Pair(1,42);
        b.pin();
        ShortcutInfo originalB=publish(1);
        assert start(originalB.target).finished;
        assert DualLedger.read(host,1).source==null;
        assert AlertDialog.prompts==0 && pins.requests==1 && am.moved.equals(List.of(41,41));
        assert Activity.launched.size()==2 && Activity.launched.get(1).key.startsWith("ms-space-");
        System.out.println("PASS new pin creates independent document without prompting or adopting old B");
    }

    static void historyCase(String mode)throws Exception{
        var path=host.getNoBackupFilesDir().toPath().resolve("space-checks-v1");
        var show=SpaceSessions.class.getDeclaredMethod("checksForHelp");
        if(mode.equals("historyTimings")){
            var clock=Class.forName("top.niunaijun.blackboxa.view.main.ShortcutTrace");
            var ctor=clock.getDeclaredConstructor();ctor.setAccessible(true);
            var note=SpaceSessions.class.getDeclaredMethod("note",String.class,String.class,int.class,clock);
            note.setAccessible(true);
            Object t=ctor.newInstance();
            note.invoke(extra,"prepare_task","hidden",7,t);
            android.os.SystemClock.now+=1234;
            note.invoke(extra,"verified","hidden",7,t);
            note.invoke(extra,"local_session","hidden",7,ctor.newInstance());
            note.invoke(extra,"private","hidden",7,t);
            String view=extra.reportForHelp();
            assert view.contains("S1 prepare_task T1 +0ms") && view.contains("S1 verified T1 +1234ms"):view;
            assert view.contains("S1 local_session T2 +0ms") && !view.contains("hidden") && !view.contains("private"):view;
            Class<?> h=Class.forName("top.niunaijun.blackboxa.view.main.ShortcutHistory");
            Field worker=h.getDeclaredField("writer");worker.setAccessible(true);
            ((java.util.concurrent.ExecutorService)worker.get(null)).submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
        }else if(mode.equals("historyTimingsRead")){
            String report=extra.reportForHelp();
            assert report.contains("Earlier process") && report.contains("S1 verified T1 +1234ms"):report;
        }else if(mode.equals("historyAliases")){
            var note=SpaceSessions.class.getDeclaredMethod("note",String.class,String.class,int.class);
            note.setAccessible(true);
            String secret="https://example.invalid/Private?token=Sensitive";
            note.invoke(extra,"launch",secret,28971);
            note.invoke(extra,"verified",secret,28971);
            note.invoke(extra,"task_missing",secret,50234);
            note.invoke(extra,"resume","spaceSecret",28971);
            note.invoke(extra,"x\nSecret",secret,28971);
            String report=extra.reportForHelp();
            assert report.contains("S1 launch") && report.contains("S1 verified") &&
                report.contains("S2 task_missing") && report.contains("S3 resume"):report;
            assert !report.contains("28971")&&!report.contains("50234")&&!report.contains("http")&&
                !report.contains("Sensitive")&&!report.contains("Secret");
            Class<?> h=Class.forName("top.niunaijun.blackboxa.view.main.ShortcutHistory");
            Field worker=h.getDeclaredField("writer");worker.setAccessible(true);
            ((java.util.concurrent.ExecutorService)worker.get(null)).submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
            String bytes=new String(java.nio.file.Files.readAllBytes(path),java.nio.charset.StandardCharsets.ISO_8859_1);
            assert !bytes.contains("Secret")&&!bytes.contains("Sensitive")&&!bytes.contains("http");
        }else if(mode.equals("historyReadAliases")){
            String report=extra.reportForHelp();
            assert report.contains("Earlier process") && report.contains("S2 task_missing") && report.contains("S3 resume"):report;
        }else if(mode.equals("historySeed")){
            var note=SpaceSessions.class.getDeclaredMethod("note",String.class);
            note.setAccessible(true);
            note.invoke(extra,"already_opening");
            for(int k=0;k<63;k++)note.invoke(extra,"resume");
            note.invoke(extra,"verified");
            note.invoke(extra,"https://unrecorded.invalid/?x=Secret");
            note.invoke(extra,"unknown_string");
            assert !extra.recentChecks().contains("Secret") && !extra.recentChecks().contains("unknown_string");
            Class<?> h=Class.forName("top.niunaijun.blackboxa.view.main.ShortcutHistory");
            Field worker=h.getDeclaredField("writer");worker.setAccessible(true);
            ((java.util.concurrent.ExecutorService)worker.get(null)).submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
            String bytes=new String(java.nio.file.Files.readAllBytes(path),java.nio.charset.StandardCharsets.ISO_8859_1);
            assert !bytes.contains("Secret")&&!bytes.contains("already_opening")&&bytes.contains("verified");
        }else{
            if(mode.equals("historyCorrupt"))java.nio.file.Files.write(path,new byte[]{1,2,3});
            if(mode.equals("historyExpired")){
                try(var expired=new java.io.DataOutputStream(java.nio.file.Files.newOutputStream(path))){
                    expired.writeInt(1);expired.writeLong(System.currentTimeMillis()-90000000L);expired.writeUTF("verified");
                }
            }
            String view=(String)show.invoke(extra);
            assert extra.recentChecks().equals("No checks in this process.");
            if(mode.equals("historyRead")){
                assert view.startsWith("Earlier process") && view.contains("verified") && view.contains("Current process");
                assert view.lines().filter("resume"::equals).count()==63;
            }else assert view.equals(extra.recentChecks()):view;
            assert Activity.launched.isEmpty() && am.moved.isEmpty();
        }
        System.out.println("PASS bounded, local diagnostics "+mode);
    }

    public static void main(String[] args)throws Exception{
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
        slots=(Object[])f.get(null);
        if(args[0].startsWith("history")){historyCase(args[0]);return;}
        if(args[0].startsWith("single")){single(args[0]);return;}
        if(args[0].equals("repin")){repin();return;}
        if(args[0].startsWith("rejoin")){rejoin(args[0]);return;}
        if(args[0].startsWith("growth")){growing(args[0]);return;}
        if(args[0].equals("twoProfiles") || args[0].equals("lostProfile")){twoProfiles(args[0].equals("lostProfile"));return;}
        if(args[0].startsWith("first")){firstRun(args[0]);return;}
        if(args[0].equals("captureLimits")){captureLimits();return;}
        if(args[0].equals("options")){options();return;}
        if(args[0].equals("extraSeed")){seedExtras();return;}
        if(args[0].startsWith("extra")){recoverExtras(args[0]);return;}
        if(args[0].equals("limits")){limits();return;}
        if(args[0].equals("emptyReset")){emptyReset();return;}
        if(args[0].equals("legacy")){legacy();return;}
        if(args[0].equals("multiple")){multiple();return;}
        if(args[0].equals("repair")){repair();return;}
        if(args[0].equals("setup")){setup();return;}
        for(String bad:List.of("http://agent.meta.ai/space/Ab","https://agent.meta.ai.evil/space/Ab",
                "https://evil@agent.meta.ai/space/x","https://agent.meta.ai/space/",
                "https://agent.meta.ai/space/a/b","https://agent.meta.ai/space/%2F",
                "https://agent.meta.ai/space/%2e%2e","https://agent.meta.ai/chat/Ab")){
            assert Rewrite.run(input(0,bad),false).target.cmp.type()==ShortcutActivity.class;
        }
        ShortcutInfo other=input(0,uri);
        other.target.action=Intent.ACTION_MAIN;
        assert Rewrite.run(other,false).target.cmp.type()==ShortcutActivity.class;
        assert Rewrite.run(input(0,null),true).target==null;
        System.out.println("PASS unrelated links, wrong actions, encoded separators, label-only update");
        Pair a=new Pair(0,41),b=new Pair(1,42);
        ShortcutInfo old=a.pin();b.pin();
        convert(a,false);
        convert(b,true);
        ShortcutInfo A=original[0],B=original[1];
        assert !A.target.action.equals(B.target.action);
        assert !A.target.action.equals(Rewrite.run(input(0,(uri+0).replace("CaSe","case")),true).target.action);
        assert !A.target.action.equals(Rewrite.run(input(0,(uri+0).replace("AbC","ABC")),true).target.action);
        assert !A.target.action.equals(Rewrite.run(input(0,(uri+0).replace("%2B","+")),true).target.action);
        BActivityThread.user=8;
        ShortcutInfo wrong=Rewrite.run(input(0,uri+0),false);
        BActivityThread.user=7;
        assert !A.target.action.equals(wrong.target.action);
        System.out.println("PASS pin/update identity, exact URI, case, query, same labels, user isolation");
        for(Pair p:List.of(a,b,a,b)){
            assert start(original[p.index].target).finished;
            p.resume();
        }
        assert am.moved.equals(List.of(41,42,41,42)):am.moved;
        assert android.app.Activity.launched.isEmpty() && pins.requests==2 && pins.updates==0;
        System.out.println("PASS actual private entry A/B/A/B: original icons, alias and native primary, no additional pin");
        pins.saved.put(wrong.id,wrong);
        reject(wrong.target);
        KeyguardManager.locked=true;reject(A.target);KeyguardManager.locked=false;
        A.enabled=false;reject(A.target);A.enabled=true;
        pins.saved.remove(old.id);reject(A.target);pins.saved.put(old.id,old);
        String raw=B.target.getStringExtra("target_intent_uri");
        B.target.putExtra("target_intent_uri",uri+"new");reject(B.target);
        B.target.putExtra("target_intent_uri",raw);
        pins.saved.remove(B.id);reject(B.target);pins.saved.put(B.id,B);
        try{DualLedger.link(host,b.binding.icon,A.target.action,b.binding.action,true);throw new AssertionError();}
        catch(java.io.IOException expected){}
        java.nio.file.Files.delete(new java.io.File(host.getNoBackupFilesDir(),"user-7/.mt3-owner").toPath());
        SpacePin.owner(7,true);
        reject(A.target);reject(B.target);
        assert am.moved.size()==4 && android.app.Activity.launched.isEmpty();
        System.out.println("PASS locked, wrong user, disabled, changed URI, removed, alias loss, duplicate, recycled user all blocked");
    }
}
