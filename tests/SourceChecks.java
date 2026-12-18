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
    static final ShortcutInfo[] original=new ShortcutInfo[2];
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

    static void legacy()throws Exception{
        ShortcutInfo old=publish(0);
        Intent view=old.target;
        view.setComponent(new android.content.ComponentName(host,ShortcutActivity.class));
        view.setAction(Intent.ACTION_MAIN);
        AlertDialog.accept=true;
        MusePins.INSTANCE.offerUpgrade(host,8,()->true);
        assert AlertDialog.prompts==0 && pins.updates==0;
        MusePins.INSTANCE.offerUpgrade(host,7,()->false);
        assert pins.updates==0;
        AlertDialog.accept=false;
        MusePins.INSTANCE.offerUpgrade(host,7,()->true);
        assert pins.updates==0;
        AlertDialog.accept=true;
        MusePins.INSTANCE.offerUpgrade(host,7,()->true);
        assert pins.updates==1 && pins.requests==0;
        assert pins.last.id.equals(old.id);
        assert MusePins.INSTANCE.valid(host,pins.last.target.action,pins.getPinnedShortcuts());
        assert DualLedger.read(host,0)==null && DualLedger.read(host,1)==null;
        assert Activity.launched.isEmpty();
        System.out.println("PASS legacy pin migration, wrong user, manager lost focus, cancel, update without auto-binding");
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
        reject(pinned.target);
        assert top.niunaijun.blackbox.DualRelay.publish(0,7,a.binding.id,null);
        a.pin();
        assert start(pinned.target).finished;a.resume();
        assert am.moved.equals(List.of(41,41,42,41));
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

    static void setup()throws Exception{
        ShortcutInfo a=publish(0);
        AlertDialog.cancel=true;
        assert start(a.target).finished && AlertDialog.prompts==1;
        assert Activity.launched.isEmpty() && DualLedger.read(host,0)==null;
        AlertDialog.cancel=false;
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
        assert start(a.target).finished && AlertDialog.prompts==3;
        DualWatch.event(guest,2);DualWatch.event(guest,3);
        assert pins.requests==0 && am.moved.equals(List.of(41,41));
        System.out.println("PASS cancel, first tap, new A, Home, confirm, resume without another pin or dialog");
        Pair b=new Pair(1,42);
        b.pin();
        ShortcutInfo originalB=publish(1);
        assert start(originalB.target).finished;
        b.resume();
        assert !DualLedger.read(host,1).primary && AlertDialog.prompts==5;
        assert start(originalB.target).finished;
        b.resume();
        assert AlertDialog.prompts==5 && pins.requests==1 && am.moved.equals(List.of(41,41,42,42));
        System.out.println("PASS first tap, choose existing B, confirm, resume through alias, no extra pin");
    }

    public static void main(String[] args)throws Exception{
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
        slots=(Object[])f.get(null);
        if(args[0].equals("legacy")){legacy();return;}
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
