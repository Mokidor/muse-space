package top.niunaijun.blackboxa.view.main;

import android.app.*;
import android.content.*;
import android.content.pm.ShortcutInfo;
import android.os.*;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.*;
import java.net.*;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.*;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;
import static top.niunaijun.blackboxa.view.main.MarkChecks.*;

/** Exercise the installed entry code, not just a classifier. The new guest receives a
 * separate class loader for its process Binder and observer table. Framework doubles
 * and the test provider are shared. ColdChecks separately tests inter-JVM lock release. */
public final class DirectChecks {
    static final DualLab lab=DualLab.INSTANCE;
    static Pair[] old;
    static ShortcutInfo[] icon;
    static Class<?> guest;
    static int prompts;
    static String mode;
    static void exitGuest() throws Exception {
        Field lock=DualLife.class.getDeclaredField("held"), key=DualLife.class.getDeclaredField("key");
        lock.setAccessible(true);key.setAccessible(true);
        FileLock held=(FileLock)lock.get(null);
        held.channel().close();lock.set(null,null);key.set(null,null);
        for(Pair x:old)((Binder)x.binding.instance).responding=false; // isBinderAlive still true
        URL classes=DualWatch.class.getProtectionDomain().getCodeSource().getLocation();
        guest=new URLClassLoader(new URL[]{classes},DirectChecks.class.getClassLoader()){
            protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
                if(!name.startsWith("top.niunaijun.blackbox.SpaceEntrance")&&!name.startsWith("top.niunaijun.blackbox.PinCapture")&&!name.startsWith(DualWatch.class.getName())&&!name.startsWith("top.niunaijun.blackbox.TabProbe"))
                    return super.loadClass(name,resolve);
                Class<?> c=findLoadedClass(name);
                if(c==null)c=findClass(name);
                if(resolve)resolveClass(c);
                return c;
            }
        }.loadClass(DualWatch.class.getName());
    }
    static void event(Activity a,int phase)throws Exception {
        guest.getMethod("event",Activity.class,int.class).invoke(null,a,phase);
    }
    static void noLaunch(int i){
        int n=Activity.launched.size(),m=am.moved.size();
        assert start(icon[i].target).finished;
        assert Activity.launched.size()==n && am.moved.size()==m:android.util.Log.events;
    }
    static void launch(int i,String which)throws Exception {
        int n=Activity.launched.size(), count=AccessibilityNodeInfo.total;
        int j=1-i;
        Object peer=slots[j];
        byte[] registration=Files.readAllBytes(ColdChecks.path("mt19-"+"AB".charAt(j)));
        if(which.equals("timeout")) Messenger.dropCheck=true;
        if(which.equals("dead")) ((Binder)old[i].binding.instance).live=false;
        if(which.equals("repeat")) BlackBoxCore.during=()->{noLaunch(i);noLaunch(j);};
        assert start(icon[i].target).finished;
        BlackBoxCore.during=null;Messenger.dropCheck=false;
        assert Activity.launched.size()==n+1 && AlertDialog.prompts==prompts:android.util.Log.events;
        assert BlackBoxCore.prepares==n+1 && am.tasks.size()==1;
        assert slots[j]==peer && !am.tasks.contains(old[i].task);
        if(n==0&&!which.equals("dead")){
            assert am.tasks.contains(old[j].task) && ((Binder)old[j].binding.instance).isBinderAlive();
            assert android.util.Log.events.contains("slot="+"AB".charAt(i)+" event=click");
            assert android.util.Log.events.contains("slot="+"AB".charAt(i)+" event=check_unavailable");
            if(!which.equals("timeout"))assert android.util.Log.events.contains("slot="+"AB".charAt(i)+" event=check_exception");
        }
        assert android.util.Log.events.contains("slot="+"AB".charAt(i)+" event=cold_same_record");
        assert !android.util.Log.events.contains("event=desktop_failed");
        Intent doc=Activity.launched.get(n);
        assert doc.watch==1 && get(slots[i],"Binding")==null;
        if(which.equals("repeat")){noLaunch(i);noLaunch(j);}
        AuraMainActivity fresh=new AuraMainActivity();fresh.task=51+i;
        ActivityManager.AppTask card=am.new AppTask();
        card.info.taskId=fresh.task;card.info.baseIntent=doc;am.tasks.add(card);
        guest.getMethod("attach",int.class,IBinder.class,String.class,boolean.class)
             .invoke(null,fresh.task,BlackBoxCore.observer,doc.key,doc.watch==1);
        View v=fresh.window.decor;
        boolean kept=which.equals("kept"),wrong=which.equals("wrong");
        AccessibilityNodeInfo x=item(X,kept&&i==0||wrong&&i==1),y=item(Y,kept&&i==1||wrong&&i==0);
        AccessibilityNodeInfo desired=i==0?x:y,alternate=i==0?y:x;
        if(kept||wrong)TabChecks.tree(v,page(),y,x);
        else TabChecks.tree(v,y,x);
        if(which.equals("extra"))TabChecks.tree(v,y,x,item("unknown",false));
        if(which.equals("missing"))TabChecks.tree(v,y);
        if(which.equals("collision")){x.name="a";y.name="A";}
        if(which.equals("resource"))desired.resource=null;
        if(which.equals("refresh"))desired.refreshHook=()->desired.resource="hatch-space-tab-unrelated";
        if(which.equals("actionError"))desired.mode=2;
        if(which.equals("actionFalse"))desired.mode=1;
        if(which.equals("tamper"))Messenger.badReady=true;
        if(which.equals("badDone"))Messenger.badDone=true;
        if(which.equals("wrongCommit"))Messenger.wrongCommit=true;
        if(which.equals("multi"))TabChecks.tree(v,item(X,true),item(Y,true));
        if(which.equals("duplicate"))TabChecks.tree(v,item(X,false),item(X,false));
        if(which.equals("delay"))Messenger.deferCold=true;
        event(fresh,1);event(fresh,2);
        if(which.equals("touch"))fresh.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
        Handler.advance(550); // inject between the first sample and midpoint
        switch(which){
            case "order":TabChecks.tree(v,x,y);break;
            case "drift":TabChecks.tree(v,item("unknown",false),x);break;
            case "focus":v.focus(false);v.focus(true);break;
            case "pause":guest.getMethod("paused",Activity.class).invoke(null,fresh);break;
            case "window":v.token=new Binder();break;
            case "revoke":lab.cancelDirect(7);break;
            case "pin":icon[j].enabled=false;break;
            case "ref":Files.delete(ref());break;
            case "repeat":noLaunch(i);break;
        }
        Handler.advance(950);
        if(which.equals("delay")){
            Handler.advance(1600);
            Messenger.delayedCold.run();
        }
        boolean good=List.of("normal","repeat","kept","timeout","dead","durable").contains(which);
        boolean acted=(good&&!kept)||List.of("badDone","post","actionError","actionFalse","touchAfter","afterChange").contains(which);
        assert desired.clicks==(acted?1:0) && alternate.clicks==0:which+" queries="+v.queries+" "+android.util.Log.events;
        assert get(slots[i],"Binding")==null;
        if(which.equals("touchAfter"))fresh.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
        if(good||which.equals("badDone")||which.equals("afterChange")||which.equals("touchAfter"))TabChecks.tree(v,page(),item(Y,i==1),item(X,i==0));
        Handler.advance(1800);
        assert get(slots[i],"Binding")==null;
        if(which.equals("afterChange"))TabChecks.tree(v,page(),item(Y,i==0),item(X,i==1));
        Handler.advance(10000);
        assert v.root.open==false && fresh.window.callback==fresh.window.base;
        assert AccessibilityNodeInfo.total==count+(acted?1:0) && alternate.clicks==0;
        assert Arrays.equals(registration,Files.readAllBytes(ColdChecks.path("mt19-"+"AB".charAt(j))));
        DualBinding result=(DualBinding)get(slots[i],"Binding");
        assert (result!=null)==good:which+" queries="+v.queries+" "+android.util.Log.events;
        assert ColdChecks.plan.present(host,i)==good && (which.equals("durable") ? ColdPermit.Companion.present(host,7) : lab.directEnabled(7))==good;
        assert Activity.launched.size()==n+1 && am.tasks.size()==2;
        assert pins.updates==0 && pins.requests==2 && AlertDialog.prompts==prompts;
        if(good){
            assert result.action.equals(icon[i].target.action) && result.task==fresh.task;
            assert v.queries.size()==10;
            event(fresh,3);
            assert start(icon[i].target).finished && am.moved.get(am.moved.size()-1)==fresh.task;
            event(fresh,2);event(fresh,3);
            assert Activity.launched.size()==n+1 && AccessibilityNodeInfo.total==count+(acted?1:0);
        }
    }
    public static void main(String[] args)throws Exception {
        mode=args[0];
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
        slots=(Object[])f.get(null);
        old=new Pair[]{new Pair(0,41),new Pair(1,42)};
        ColdChecks.card(old[0]);ColdChecks.card(old[1]);
        icon=new ShortcutInfo[]{old[0].pin(),old[1].pin()};
        provision(old[0],old[1]);am.moved.clear();
        assert !lab.directEnabled(7);
        if(mode.equals("expired")) {
            Handler.advance(301000); AlertDialog.accept=true;
            lab.authorizeDirect(host,7,()->true);
            assert !lab.directEnabled(7) && !ColdChecks.plan.present(host,0);
            System.out.println("PASS mt22 expired review rejected");
            return;
        }
        AlertDialog.accept=true;
        lab.authorizeDirect(host,7,()->true);
        assert lab.directEnabled(7):android.util.Log.events;
        prompts=AlertDialog.prompts;
        android.util.Log.events.clear();
        if(mode.equals("held")){
            ((Binder)old[0].binding.instance).responding=false;
            noLaunch(0);Messenger.dropCheck=true;noLaunch(1);
            assert BlackBoxCore.prepares==0 && am.tasks.size()==2;
        }else if(mode.equals("live")){
            assert start(icon[0].target).finished && am.moved.equals(List.of(41));
            assert BlackBoxCore.prepares==0;
        }else{
            exitGuest();
            if(mode.equals("negative")){
                Messenger.negative=true;
                noLaunch(0);assert BlackBoxCore.prepares==0;
            }else if(mode.equals("peer")||mode.equals("boot")||mode.equals("revokeBefore")||mode.equals("conflict")){
                if(mode.equals("peer"))old[1].task.info.numActivities=2;
                if(mode.equals("conflict"))old[0].task.info.numActivities=2;
                if(mode.equals("boot"))Settings.Global.count++;
                if(mode.equals("revokeBefore")){lab.cancelDirect(7);AlertDialog.accept=false;}
                noLaunch(0);
                assert BlackBoxCore.prepares==0 && am.tasks.size()==2;
            }else if(mode.equals("AB")||mode.equals("BA")){
                int i=mode.equals("AB")?0:1;
                launch(i,"normal");launch(1-i,"normal");
                assert lab.tabPair(host,7,-1)!=null && AccessibilityNodeInfo.total==2;
            }else if(mode.equals("A")||mode.equals("B")) launch(mode.equals("A")?0:1,"normal");
            else launch(0,mode);
        }
        System.out.println("PASS mt22 "+mode+" launches="+Activity.launched.size()+" clicks="+AccessibilityNodeInfo.total);
    }
}
