package top.niunaijun.blackboxa.view.main;

import android.app.*;
import android.content.*;
import android.content.pm.ShortcutInfo;
import android.os.*;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import top.niunaijun.blackbox.*;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import static android.content.Context.*;
import static top.niunaijun.blackboxa.view.main.PinTest.*;

/** Real file locks across JVMs. Android task, pin, permission dialog and service doubles. */
public class ColdChecks {
    static final ColdPlan.Companion plan=ColdPlan.Companion;
    static Pair a,b;
    static boolean tagged;
    static ShortcutInfo A,B;
    static Path path(String name){return host.getNoBackupFilesDir().toPath().resolve(name);}
    static void denied(Intent request){
        int n=Activity.launched.size(),before=am.moved.size();
        assert start(request).finished;
        assert Activity.launched.size()==n && am.moved.size()==before;
        assert AccessibilityNodeInfo.total==0;
    }
    static void card(Pair p) throws Exception {
        ComponentName component=new ComponentName(host,ProxyActivity.P0.class);
        p.task.info.baseIntent.cmp=component;
        p.task.info.baseIntent.flags=0x18082000;
        slot.getMethod("setProxy",ComponentName.class).invoke(p.s,component);
    }
    static void waitForLock() throws Exception {
        Method m=DualLife.class.getDeclaredMethod("hold");m.setAccessible(true);
        String id=(String)m.invoke(null);
        assert id!=null;
        System.out.println(id);System.out.flush();
        System.in.read();
    }
    static String enroll() throws Exception {
        ProcessBuilder builder=new ProcessBuilder("java","-ea","-Dtest.dir="+System.getProperty("test.dir"),
                "-cp",System.getProperty("java.class.path"),ColdChecks.class.getName(),"hold");
        java.lang.Process child=builder.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String key;
        try {
            key=new java.io.BufferedReader(new java.io.InputStreamReader(child.getInputStream())).readLine();
            assert DualLife.inspect(host,key)==DualLife.State.HELD;
            plan.enroll(host,a.binding,key);
            plan.enroll(host,b.binding,key);
            assert plan.inspect(host,0,A.target.action)==null;
        } finally { child.getOutputStream().close(); assert child.waitFor()==0; }
        assert DualLife.inspect(host,key)==DualLife.State.RELEASED;
        return key;
    }
    static void completeA() throws Exception {
        assert Activity.launched.size()==1 && BlackBoxCore.observer!=null;
        Intent incoming=Activity.launched.get(0);
        assert slots[0]!=null && get(slots[0],"Binding")==null;
        denied(A.target);denied(B.target);
        AuraMainActivity guest=new AuraMainActivity();guest.task=51;
        ActivityManager.AppTask t=am.new AppTask();
        t.info.taskId=51;t.info.baseIntent=incoming;am.tasks.add(t);
        DualWatch.attach(51,BlackBoxCore.observer,incoming.key);
        if(tagged)MarkChecks.tree(guest.window.decor,MarkChecks.Y,MarkChecks.X,-1);
        DualWatch.event(guest,1);DualWatch.event(guest,2);
        Handler.advance(6400);
        if(tagged){
            MarkChecks.result(0,"重建","跨重启","顺序变","无选中信号");
            assert guest.window.decor.queries.size()==2;
            assert get(slots[0],"Binding")==null && AccessibilityNodeInfo.total==0;
        }else assert guest.window.decor.queries.isEmpty();
        DualWatch.event(guest,3);
        AlertDialog.accept=false;int n=AlertDialog.prompts;
        denied(A.target);
        assert AlertDialog.prompts==n+1 && get(slots[0],"Binding")==null;
        AlertDialog.accept=true;
        assert start(A.target).finished;
        assert get(slots[0],"Binding")!=null && am.moved.equals(List.of(51)):am.moved;
        assert ((DualBinding)get(slots[0],"Binding")).action.equals(A.target.action);
        DualWatch.event(guest,2);DualWatch.event(guest,3);
        assert start(A.target).finished && am.moved.equals(List.of(51,51));
        DualWatch.event(guest,2);DualWatch.event(guest,3);
        assert plan.enabled(host,7,0) && plan.inspect(host,0,A.target.action)==null;
        assert pins.updates==0 && pins.requests==2 && AccessibilityNodeInfo.total==0;
    }
    public static void main(String[] args)throws Exception {
        String mode=args[0];
        tagged=mode.equals("tagged");
        if(tagged)mode="reboot";
        if(mode.equals("hold")){waitForLock();return;}
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
        slots=(Object[])f.get(null);
        a=new Pair(0,41);b=new Pair(1,42);card(a);card(b);
        A=a.pin();B=b.pin();
        if(tagged){MarkChecks.provision(a,b);am.moved.clear();}
        if(mode.equals("live")||mode.equals("lost")||mode.equals("cancel")){
            AlertDialog.accept=true;
            DualLab.INSTANCE.coldSettings(host,7,()->true);
            assert plan.enabled(host,7,0) && plan.enabled(host,7,1):android.util.Log.events;
            assert plan.inspect(host,0,A.target.action)==null;
            if(mode.equals("cancel")){
                DualLab.INSTANCE.clearCold(host,7);
                assert !plan.present(host,0) && !plan.present(host,1);
            }
            for(Pair pair:List.of(a,b)){
                ((Binder)((Messenger)get(pair.s,"Observer")).getBinder()).responding=false;
            }
            slots[0]=slots[1]=null;
            if(mode.equals("live")){
                assert start(B.target).finished && am.moved.equals(List.of(42));
                assert slots[1]!=null && slots[0]==null;
            }else{
                BlackBoxCore.server=new DualRelay();
                denied(A.target);denied(B.target);
            }
            assert BlackBoxCore.prepares==0 && Activity.launched.isEmpty() && am.tasks.size()==2;
            System.out.println("PASS cold "+(tagged?"tagged":mode)+": manager loss, live lock or revoked setting, no replacement");
            return;
        }
        String life=mode.equals("legacy")?null:enroll();
        if(mode.equals("same")){
            ((Binder)a.binding.process).live=false;
            ((Binder)a.binding.instance).live=false; ((Binder)b.binding.instance).live=false;
        }else{
            slots[0]=slots[1]=null;
            BlackBoxCore.server=new DualRelay();
        }
        if(mode.equals("absent")||mode.equals("legacy"))am.tasks.clear();
        if(mode.equals("reboot")){
            Settings.Global.count++;
            denied(A.target); // a non-empty record from another boot is ambiguous
            for(Pair p:List.of(a,b)){p.task.info.numActivities=0;p.task.info.isRunning=false;}
            UserManager.unlocked=false;denied(A.target);UserManager.unlocked=true;
            KeyguardManager.locked=true;denied(A.target);KeyguardManager.locked=false;
        }
        if(mode.equals("legacy")){
            denied(A.target);denied(B.target);
            assert BlackBoxCore.prepares==0;
        }else if(mode.equals("corrupt")){
            Files.write(path("mt19-A"),new byte[]{19});
            denied(A.target);
            Files.delete(path("mt19-life-"+life));denied(B.target);
            assert BlackBoxCore.prepares==0;
        }else if(mode.equals("reject")){
            AlertDialog.accept=true;
            denied(new Intent(host,DualEntryActivity.class).setAction(A.target.action+"x"));
            A.enabled=false;denied(A.target);A.enabled=true;
            BlackBoxCore.installed=false;denied(A.target);BlackBoxCore.installed=true;
            Settings.Global.count=-1;denied(A.target);Settings.Global.count=11;
            ActivityManager.AppTask extra=am.new AppTask();
            extra.info.taskId=44;extra.info.baseIntent=a.task.info.baseIntent;am.tasks.add(extra);
            denied(A.target);am.tasks.remove(extra);
            a.task.info.numActivities=2;denied(A.target);a.task.info.numActivities=1;
            a.task.info.baseIntent.flags=0;denied(A.target);a.task.info.baseIntent.flags=0x18082000;
            a.task.info.baseIntent.cmp=new ComponentName(host,MainActivity.class);denied(A.target);
            a.task.info.baseIntent.cmp=new ComponentName(host,ProxyActivity.P0.class);
            a.task.info.baseIntent.key="ms-dual-"+UUID.randomUUID();denied(A.target);
            a.task.info.baseIntent.key="ms-dual-"+new UUID(0,41);
            Files.delete(path("user-7/.mt3-owner"));DualLedger.scope(7,true);denied(A.target);
            assert BlackBoxCore.prepares==0 && am.tasks.size()==2;
        }else if(mode.equals("races")){
            AlertDialog.accept=true;
            BlackBoxCore.during=()->{denied(B.target);A.enabled=false;};
            denied(A.target);
            assert am.tasks.size()==2 && BlackBoxCore.prepares==1 && plan.present(host,0);
            A.enabled=true;BlackBoxCore.during=null;
            a.task.fail=true;denied(A.target);
            assert !plan.present(host,0);a.task.fail=false;denied(A.target);
            assert BlackBoxCore.prepares==2 && plan.present(host,1);
        }else{
            byte[] peer=Files.readAllBytes(path("mt19-B"));
            boolean record=mode.equals("same")||mode.equals("manager");
            if(record){AlertDialog.accept=false;denied(A.target);assert plan.present(host,0);}
            AlertDialog.accept=true;
            assert start(A.target).finished;
            assert !plan.present(host,0) && BlackBoxCore.prepares==1:android.util.Log.events;
            assert !am.tasks.contains(a.task) && am.tasks.contains(b.task)!=mode.equals("absent");
            if(mode.equals("same"))((Binder)a.binding.process).live=true;
            completeA();
            assert Arrays.equals(peer,Files.readAllBytes(path("mt19-B")));
            assert start(B.target).finished && Activity.launched.size()==2:android.util.Log.events;
            assert BlackBoxCore.prepares==2 && pins.updates==0 && AccessibilityNodeInfo.total==0;
            assert am.tasks.size()==1 && am.tasks.get(0).info.taskId==51;
        }
        System.out.println("PASS cold "+(tagged?"tagged":mode)+": no tab action, no pin change");
    }
}
