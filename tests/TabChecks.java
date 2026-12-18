package top.niunaijun.blackboxa.view.main;

import android.content.Context;
import android.content.pm.ShortcutInfo;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Messenger;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import top.niunaijun.blackbox.DualWatch;
import top.niunaijun.blackboxa.view.main.PinTest.Pair;

/** In-process synthetic semantics. Exercise the actual manager, task, messenger and scan paths. */
public final class TabChecks {
    private static final TabLab lab = TabLab.INSTANCE;
    private static Pair a, b;
    private static ShortcutInfo A, B;

    static Object call(String name, int option) throws Exception {
        boolean arm = name.startsWith("arm");
        Method m = TabLab.class.getDeclaredMethod(arm ? "arm" : name, arm ?
                new Class[]{Context.class, int.class, int.class} : new Class[]{Context.class, int.class});
        m.setAccessible(true);
        return m.invoke(lab, arm ? new Object[]{PinTest.host, name.equals("armWrong") ? 8 : 7, option} : new Object[]{PinTest.host, 7});
    }
    static Object field(String name) throws Exception {
        Field f = TabLab.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }
    static void result(String... parts) throws Exception {
        String text = (String)field("report");
        for (String part : parts) assert text.contains(part):text;
        assert !text.contains("synthetic") && !text.contains("hatch-") && !text.contains("private");
    }
    static void arm(int option) throws Exception {
        assert Boolean.TRUE.equals(call("arm",option));
    }
    static void tap(Pair target, ShortcutInfo shortcut) {
        assert PinTest.start(shortcut.target).finished;
        target.resume();
    }
    static AccessibilityNodeInfo item(String suffix, boolean selected, boolean lazy) {
        AccessibilityNodeInfo n = new AccessibilityNodeInfo();
        String id = "hatch-space-tab-" + suffix;
        if (lazy) n.tag = id; else n.resource = id;
        n.name = "synthetic" + (lazy ? "First" : "Second");
        n.selected = selected && lazy;
        n.checked = selected && !lazy;
        n.clickable = !selected;
        n.action = !selected && lazy;
        return n;
    }
    static void tree(View v, AccessibilityNodeInfo... nodes) { v.root.children = nodes; }
    static void reset() throws Exception {
        Method m=TabLab.class.getDeclaredMethod("clear");m.setAccessible(true);m.invoke(lab);
        assert field("prior")==null && field("sample")==null && (int)field("step")==0;
    }
    static void compare(int n, boolean valid, String... parts) throws Exception {
        String report=(String)field("comparison");
        assert !report.contains("synthetic") && !report.contains("hatch-") && !report.contains("private");
        for(String part:parts)assert report.contains(part):report;
        assert (int)field("step")==n && (field("sample")!=null)==valid:report;
        assert field("pending")==null;
        for(Object anchor:(Object[])field("anchors"))assert anchor==null;
        assert Boolean.valueOf(valid).equals(call("record",0));
        assert (int)field("step")==n+(valid?1:0);
    }
    static void chatResult(Object original,String... parts) throws Exception {
        String text=(String)field("chatReport");
        for(String part:parts)assert text.contains(part):text;
        assert !text.contains("hatch-") && !text.contains("synthetic") && !text.contains("private");
        assert field("prior")==original && (int)field("step")==5;
        assert field("sample")==null && field("pending")==null && field("trial")==null;
        for(Object anchor:(Object[])field("anchors"))assert anchor==null;
    }
    static boolean landing(int user,int choice) throws Exception {
        Method m=TabLab.class.getDeclaredMethod("confirmLanding",Context.class,int.class,int.class);
        m.setAccessible(true);
        return (boolean)m.invoke(lab,PinTest.host,user,choice);
    }
    static void beginSeries(int option,Pair target,ShortcutInfo icon) throws Exception {
        target.guest.window.decor.queries.clear();
        arm(option);assert PinTest.start(icon.target).finished;
        DualWatch.event(target.guest,2);
        Handler.advance(0);
    }
    static void endSeries(Pair target) {
        View v=target.guest.window.decor;
        assert !v.root.open && v.observer.listener==null && v.attachment==null;
        DualWatch.event(target.guest,3);
    }
    static void exact(View v,long start){
        assert v.queries.equals(java.util.List.of(start,start+500,start+2000,start+5000,start+9000)):v.queries;
    }
    static void series(View x,View y) throws Exception {
        Object original=field("prior");
        Handler.simulated=true;
        AccessibilityNodeInfo left=item("X",false,true),right=item("x",false,false);
        left.name=right.name=null;left.unknown=right.unknown=true;right.action=true;
        AccessibilityNodeInfo chosen=item("X",true,true);chosen.name=null;
        AccessibilityNodeInfo extra=item("other",false,false);extra.name=null;
        tree(x,left,right);tree(y,right,left);
        // Start just before the arm deadline. Prior phase timers must not truncate observation.
        x.queries.clear();arm(24);Handler.advance(44900);
        assert PinTest.start(A.target).finished;
        long start=SystemClock.now;
        DualWatch.event(a.guest,2);Handler.advance(8999);assert field("trial")!=null;
        Handler.advance(1);endSeries(a);exact(x,start);
        chatResult(original,"分时短对照","末两点观测稳定","正向 0","无正向信号不能判定聊天","A 唯一 ? · 是/是/是","B 唯一 ? · 是/是/是");
        assert landing(7,0);chatResult(original,"不能确认页面");
        // Delay initial focus. Stabilize on an extra marker, keep target and set conclusions separate.
        tree(y,extra,chosen,right);y.focus(false);
        beginSeries(25,b,B);Handler.advance(2000);assert y.queries.isEmpty();
        y.focus(true);start=SystemClock.now;Handler.advance(9000);endSeries(b);exact(y,start);
        chatResult(original,"两项信号一致","整体稳定性未确认","参考集合不一致","额外项同首次","A 唯一 选中");
        assert landing(7,1);
        // Simulate a real change of roots/children after 2 seconds, no second resume.
        tree(x,chosen,right,extra);start=SystemClock.now;beginSeries(24,a,A);
        Handler.advance(2100);x.root=new AccessibilityNodeInfo();tree(x,right,left);
        Handler.advance(6900);endSeries(a);exact(x,start);
        chatResult(original,"2000ms · 3 项，正向 1","5000ms · 2 项，正向 0","末两点观测稳定");
        assert landing(7,3);
        tree(x,extra);start=SystemClock.now;beginSeries(26,a,A);
        Handler.advance(501);tree(x,right,left);Handler.advance(8499);endSeries(a);exact(x,start);
        chatResult(original,"分时自然等待","0ms · 1 项","A 缺失","B 缺失","9000ms · 2 项","末两点观测稳定");
        assert landing(7,0);
        // Reordering is irrelevant; real capability changes are not.
        beginSeries(24,a,A);Handler.advance(5100);left.action=false;tree(x,left,right);
        Handler.advance(3900);endSeries(a);left.action=true;
        chatResult(original,"信号变化","整体稳定性未确认");assert landing(7,0);
        // Conflict and missed deadlines must never be silently reused as successful samples.
        beginSeries(24,a,A);Handler.advance(5100);tree(x,left,left,right);Handler.advance(3900);endSeries(a);
        chatResult(original,"A 重复","整体稳定性未确认");assert landing(7,0);
        tree(x,left,right);beginSeries(24,a,A);Handler.advance(2000);
        SystemClock.now+=3400;Handler.advance(3600);endSeries(a);
        assert x.queries.size()==4;chatResult(original,"漏采","整体稳定性未确认");assert landing(7,3);
        tree(y,extra,right,chosen);beginSeries(27,b,B);Handler.advance(5000);
        AccessibilityNodeInfo other=item("different",false,true);other.name=null;
        tree(y,other,right,chosen);Handler.advance(4000);endSeries(b);
        chatResult(original,"额外项异于首次","两项信号一致，集合变化","整体稳定性未确认");assert landing(7,1);
        // Loss and regain between two scheduled frames must invalidate the whole run.
        for(int scenario=0;scenario<6;scenario++){
            beginSeries(24,a,A);Handler.advance(501);
            if(scenario==0){x.focus(false);x.focus(true);}
            if(scenario==1)DualWatch.paused(a.guest);
            if(scenario==2)x.attachment.onViewDetachedFromWindow(x);
            if(scenario==3)x.token=new android.os.Binder();
            if(scenario==4)b.task.info.numActivities=2;
            if(scenario==5){assert lab.take(B.target.getAction())==null;}
            Handler.advance(13500);b.task.info.numActivities=1;
            assert x.queries.size()==(scenario==4?3:2):x.queries;
            endSeries(a);chatResult(original,"已中止","未采，未知");assert !landing(7,0);
        }
        x.focus(false);beginSeries(24,a,A);Handler.advance(2600);x.focus(true);
        assert x.queries.isEmpty();endSeries(a);chatResult(original,"已中止");
        for(int bad=7;bad<=9;bad++){
            Messenger.tamper=bad;beginSeries(24,a,A);Handler.advance(14000);
            Messenger.tamper=0;endSeries(a);chatResult(original,"已中止");assert !landing(7,0);
        }
        Messenger.delayTab=true;beginSeries(24,a,A);Messenger.delayTab=false;
        Handler.advance(500);endSeries(a);chatResult(original,"已中止");
        beginSeries(24,a,A);Messenger.tabReply.run();Handler.advance(9000);endSeries(a);
        chatResult(original,"末两点观测稳定");assert landing(7,0);
        Handler.advance(46000);assert x.queries.size()==5;Handler.simulated=false;
        System.out.println("PASS timed: 5 fresh roots at 0/500/2000/5000/9000, delayed focus, stale timers, manual change, one-to-two recovery, extra sets, capability, missed/late frames, abort on focus/pause/detach/token/peer/wrong click, 2 tasks, no polling beyond session");
    }

    static void chat(View x,View y) throws Exception {
        Object original=field("prior");
        AccessibilityNodeInfo left=item("X",false,true),right=item("x",false,false);
        left.unknown=right.unknown=true;left.name=right.name=null;
        right.action=true;
        AccessibilityNodeInfo body=new AccessibilityNodeInfo();body.scroll=body.forbidDescription=true;
        AccessibilityNodeInfo child=new AccessibilityNodeInfo();
        child.forbidDescription=true;child.parent=left;
        left.children=new AccessibilityNodeInfo[]{child};
        tree(x,body,right,left);tree(y,left,body,right);
        arm(20);tap(a,A);
        chatResult(original,"手动短对照 · 任务 A","正向选中 0，集合一致","A · 唯一出现，选中态未知",
                "B · 唯一出现，选中态未知","可点击 是，声明点击动作 是，启用 是","无法据此判断落点");
        assert !Boolean.TRUE.equals(call("arm",21));
        assert !landing(8,0) && !landing(7,9) && landing(7,0) && !landing(7,0);
        chatResult(original,"目视 · 主聊天","不能确认页面");
        right.unknown=false;right.clickable=false;right.enabled=false;
        left.action=false;
        arm(21);tap(b,B);chatResult(original,"任务 B","A · 唯一出现，选中态未知",
                "可点击 是，声明点击动作 否，启用 是","B · 唯一出现，明确未选","可点击 否，声明点击动作 是，启用 否");
        assert landing(7,0);
        tree(x,item("X",true,true),right);arm(20);tap(a,A);assert landing(7,1);
        chatResult(original,"A · 唯一出现，选中","目视 · 目标 A","选中信号与目视一致");
        tree(x,item("x",true,false),left);arm(20);tap(a,A);assert landing(7,2);
        chatResult(original,"B · 唯一出现，选中","目视 · 目标 B","选中信号与目视一致");
        arm(22);tap(a,A);assert landing(7,0);
        chatResult(original,"自然等待后 · 任务 A","选中信号与目视不一致");
        tree(y,body);arm(23);tap(b,B);assert landing(7,0);
        chatResult(original,"集合不一致","A · 未读到","B · 未读到","不能确认页面");
        tree(y,left);arm(21);tap(b,B);assert landing(7,3);
        chatResult(original,"集合不一致","A · 唯一出现","B · 未读到","不判定");
        tree(y,left,right,item("Other",true,true));arm(21);tap(b,B);assert landing(7,1);
        chatResult(original,"集合不一致","不能确认页面");
        tree(y,left,right,left);arm(21);tap(b,B);assert landing(7,0);
        chatResult(original,"集合未知","A · 重复","B · 出现一次，有冲突");
        tree(y,item("X",false,true),item("x",false,true));arm(21);tap(b,B);assert landing(7,1);
        chatResult(original,"冲突","不能确认页面");
        tree(y,item("X",true,true),item("x",true,false));arm(21);tap(b,B);assert landing(7,2);
        chatResult(original,"正向选中 2","集合未知","不能确认页面");
        tree(y,left,right);arm(20);tap(b,B);chatResult(original,"未知");assert !landing(7,0);
        arm(21);SystemClock.now+=45001;tap(b,B);chatResult(original,"未知");assert !landing(7,0);
        y.focus=false;arm(21);tap(b,B);int before=y.root.queries;
        y.focus=true;y.frame.run();assert y.root.queries==before;chatResult(original,"未知");
        left.window=8;arm(21);tap(b,B);left.window=1;chatResult(original,"未知");assert !landing(7,0);
        for(int i=1;i<=6;i++){
            Messenger.tamper=i;
            arm(21);tap(b,B);chatResult(original,"未知");assert !landing(7,0);
        }
        Messenger.tamper=0;
        Messenger.delayTab=true;arm(21);tap(b,B);Messenger.delayTab=false;
        chatResult(original,"未知");arm(20);Messenger.tabReply.run();
        assert field("reading")==null;tap(a,A);assert landing(7,2);
        chatResult(original,"任务 A","选中信号与目视一致");
        Messenger.tabReply.run();chatResult(original,"任务 A","选中信号与目视一致");
        arm(21);tap(b,B);a.task.info.numActivities=2;
        assert !landing(7,0);a.task.info.numActivities=1;assert landing(7,0);
        assert field("prior")==original;
        Messenger.delayTab=true;arm(20);tap(a,A);Messenger.delayTab=false;
        lab.invalidated(b.binding);Messenger.tabReply.run();
        assert field("reading")==null && field("prior")==null && (int)field("step")==0;
        assert !Boolean.TRUE.equals(call("arm",21));
        System.out.println("PASS chat: complete reference only, both tasks, simultaneous flags, unknown vs explicitly off, independent action/enabled, visual A/B, manual vs natural, mismatch, missing/extra, duplicate, name collision, multi-selection, focus/window/task, wrong icon, timeout, 6 invalid envelopes, late replies and no checkpoint mutation");
    }
    static boolean approve(int slot,Object consent) throws Exception {
        Method m=TabLab.class.getDeclaredMethod("startTrial",Context.class,int.class,int.class,android.os.IBinder.class);
        m.setAccessible(true);
        return (boolean)m.invoke(lab,PinTest.host,7,28+slot,consent);
    }
    static AccessibilityNodeInfo mark(String id,boolean on){
        AccessibilityNodeInfo n=item(id,on,true);n.unknown=true;n.name=null;return n;
    }
    static void prepare(View x,View y,boolean bad) throws Exception {
        reset();
        for(int i=0;i<5;i++){
            assert !approve(0,field("prior"));
            View v=i%2==0?x:y;
            boolean first=i==0||i==2;
            tree(v,mark("X",first),mark("x",!first));
            if(bad && i==0)v.root.children[1].action=false;
            arm(10+i);if(i%2==0)tap(a,A);else tap(b,B);
            compare(i,true);
        }
    }
    static void beginTap(Pair p,ShortcutInfo icon)throws Exception{
        assert approve(p.index,field("prior"));
        assert !approve(p.index,field("prior"));
        assert PinTest.start(icon.target).finished;
        DualWatch.event(p.guest,2);Handler.advance(0);
    }
    static void experiments(View x,View y)throws Exception{
        assert AccessibilityNodeInfo.total==0;
        Handler.simulated=true;
        prepare(x,y,true);
        tree(x,mark("X",false),mark("x",false));beginTap(a,A);Handler.advance(9500);endSeries(a);
        chatResult(field("prior"),"条件不符");assert AccessibilityNodeInfo.total==0;
        prepare(x,y,false);
        Object ref=field("prior");
        assert !approve(0,new android.os.Binder()) && !Boolean.TRUE.equals(call("arm",28));
        assert approve(0,ref);lab.cancelTap();tap(a,A);
        assert approve(0,ref);tap(b,B);tap(a,A);
        assert approve(0,ref);Handler.advance(15001);tap(a,A);
        assert approve(0,ref);assert lab.take(A.target.getAction())!=null;assert lab.take(A.target.getAction())==null;
        tap(a,A);assert AccessibilityNodeInfo.total==0;
        for(int i=0;i<5;i++){
            Pair p=i==1?b:a;
            View v=p.guest.window.decor;
            AccessibilityNodeInfo left=mark("X",false),right=mark("x",false);
            tree(v,right,left);left.mode=i==2?1:i==3?2:0;
            beginTap(p,i==1?B:A);
            Handler.advance(1999);assert AccessibilityNodeInfo.total==i;
            Handler.advance(1);
            assert left.clicks==1-p.index && right.clicks==p.index:field("chatReport");
            Messenger.commit.run(); // replay must never execute twice
            Handler.advance(12000);endSeries(p);
            assert AccessibilityNodeInfo.total==i+1;
            chatResult(ref,i==2?"返回 false":i==3?"动作异常":"返回 true","已中止");
        }
        for(int i=0;i<5;i++){
            Pair p=i==1?b:a;
            View v=p.guest.window.decor;
            AccessibilityNodeInfo left=mark("X",false),right=mark("x",false);
            tree(v,left,right);left.mode=i==3?1:i==4?2:0;
            beginTap(p,i==1?B:A);Handler.advance(2000);
            assert left.clicks==1-p.index && right.clicks==p.index:field("chatReport");
            if(i<2)tree(v,mark("X",i==0),mark("x",i==1),mark("extra",false));
            Handler.advance(11000);endSeries(p);
            chatResult(ref,i==3?"返回 false":i==4?"动作异常":"返回 true",
                    i<2?"末两次均仅目标正向选中":"目标落点未确认");
            assert landing(7,i<2?i+1:0);
            if(i<2)chatResult(ref,"选中信号与目视一致");
        }
        int base=AccessibilityNodeInfo.total;
        for(int i=0;i<38;i++){
            AccessibilityNodeInfo left=mark("X",false),right=mark("x",false);
            tree(x,left,right);android.os.IBinder token=x.token;
            if(i<12)Messenger.tamper=i+1;
            if(i==12)left.enabled=false;
            if(i==13)left.visible=false;
            if(i==14)tree(x,left,right,left);
            if(i==15)tree(x,mark("X",true),right,mark("extra",false));
            if(i==16)tree(x,left,mark("x",true));
            if(i==17)left.action=false;
            if(i==18)left.clickable=false;
            if(i==19)left.mode=3;
            if(i==20)left.refreshHook=()->left.enabled=false;
            if(i==21)Messenger.change=()->tree(x,mark("other",false),right);
            if(i==22)Messenger.change=()->tree(x,left,right,mark("extra",false));
            if(i==23)Messenger.delayCommit=true;
            if(i==24)left.refreshHook=()->x.focus(false);
            if(i==25)left.refreshHook=()->left.data.putString(AccessibilityNodeInfo.EXTRA,"hatch-space-tab-x");
            beginTap(a,A);Handler.advance(501);
            if(i==26)x.focus(false);
            if(i==27)lab.cancelTap();
            if(i==28)x.token=new android.os.Binder();
            if(i==29)b.task.info.numActivities=2;
            if(i==30)DualWatch.paused(a.guest);
            if(i==31)assert lab.take(B.target.getAction())==null;
            if(i==32)SystemClock.now+=2000;
            if(i==33)right.unknown=false;
            if(i==34)DualWatch.event(b.guest,2);
            if(i==35)Messenger.change=()->tree(x,mark("X",true),right);
            if(i==36)Messenger.change=()->tree(x,left,right,mark("X",false));
            if(i==37)Messenger.change=()->left.action=false;
            if(i==23){Handler.advance(2400);Messenger.commit.run();}
            Handler.advance(15000);Messenger.tamper=0;Messenger.delayCommit=false;Messenger.change=null;
            if(i==34)DualWatch.event(b.guest,3);
            b.task.info.numActivities=1;x.token=token;x.focus(true);endSeries(a);
            assert AccessibilityNodeInfo.total==base:i;
            chatResult(ref,i==15?"目标已有选中信号":"不重试");
            assert field("reading")==null;
        }
        Handler.advance(46000);assert AccessibilityNodeInfo.total==10;
        Handler.simulated=false;reset();
        System.out.println("PASS single action: 5 replay + 5 completed A/B, true without selection, false/throw, visual, 38 negative cases, wrong consent, incomplete calibration, user cancel, expiry, wrong/double icons; no fallback");
    }

    static void space(View v,int slot){
        tree(v,mark("X",slot==0),mark("x",slot==1),mark("extra",false));
    }
    static void startReturn(Pair p,ShortcutInfo icon)throws Exception{
        p.guest.window.decor.queries.clear();
        assert approve(p.index+2,field("prior"));
        assert !approve(p.index+2,field("prior"));
        assert PinTest.start(icon.target).finished;
        DualWatch.event(p.guest,2);Handler.advance(0);
    }
    static void manualReturn(View x,View y)throws Exception{
        Handler.simulated=true;
        int count=AccessibilityNodeInfo.total;
        prepare(x,y,false);
        Object ref=field("prior");
        assert !approve(2,null) && !approve(3,new android.os.Binder());
        assert !Boolean.TRUE.equals(call("arm",30));
        assert approve(2,ref);lab.cancelTap();tap(a,A);
        assert approve(2,ref);tap(b,B);tap(a,A);
        assert approve(2,ref);Handler.advance(15001);tap(a,A);
        assert AccessibilityNodeInfo.total==count;
        for(int scenario=0;scenario<8;scenario++){
            Pair p=scenario%2==0?a:b;View v=p.guest.window.decor;
            space(v,p.index);
            long t=SystemClock.now;
            startReturn(p,p==a?A:B);
            Handler.advance(3000);
            AccessibilityNodeInfo left=mark("X",false),right=mark("x",false);
            AccessibilityNodeInfo target=p==a?left:right;
            target.mode=scenario==4?1:scenario==5?2:0;
            tree(v,right,left);
            Handler.advance(3999);assert AccessibilityNodeInfo.total==count;
            Handler.advance(1);assert target.clicks==1 && AccessibilityNodeInfo.total==++count:field("chatReport");
            if(scenario==7)Messenger.commit.run();
            if(scenario<2||scenario==3)space(v,p.index);
            if(scenario==6)space(v,1-p.index);
            Handler.advance(2000);
            if(scenario==3)tree(v,mark("X",false),mark("x",false));
            Handler.advance(9000);endSeries(p);
            assert AccessibilityNodeInfo.total==count;
            if(scenario==7){
                chatResult(ref,"已中止","动作返回 true");assert !landing(7,0);continue;
            }
            assert v.queries.equals(java.util.List.of(t,t+500,t+2000,t+5000,t+5500,t+7000,t+7000,t+9000,t+11000)):v.queries;
            chatResult(ref,"模拟回退实验",scenario==4?"返回 false":scenario==5?"动作异常":"返回 true",
                    scenario<2?"末两次均仅目标正向选中":scenario==6?"末两次仅另一项":"目标落点未确认");
            if(scenario==3)chatResult(ref,"9 秒 · 仅 B 选中","11 秒 · 无正向信号");
            assert landing(7,scenario<2?p.index+1:3);
            if(scenario<2)chatResult(ref,"选中信号与目视一致");
        }
        for(Pair p:new Pair[]{a,b}){
            View v=p.guest.window.decor;space(v,p.index);
            startReturn(p,p==a?A:B);Handler.advance(16000);endSeries(p);
            assert v.queries.size()==8 && AccessibilityNodeInfo.total==count;
            chatResult(ref,"第 5 秒仍为原目标","未点击","末两次均仅目标正向选中");
            assert landing(7,p.index+1);
        }
        for(int i=0;i<42;i++){
            space(x,0);
            android.os.IBinder old=x.token;
            if(i==0)tree(x,mark("X",true));
            if(i==1)tree(x,mark("X",false),mark("x",false));
            if(i==2)space(x,1);
            if(i==3)tree(x,mark("X",true),mark("X",true),mark("x",false));
            if(i==4)tree(x,mark("X",true),mark("x",true),mark("extra",false));
            if(i==5)x.root.children[0].enabled=false;
            if(i==6)x.root.children[0].clickable=true;
            if(i==7)x.root.children[1].action=false;
            if(i==8)x.root.children[2].selected=true;
            if(i==9)x.root.children[1].visible=false;
            if(i==10)Messenger.tamper=13;
            if(i==11)Messenger.tamper=14;
            if(i==12)Messenger.tamper=15;
            if(i==13)Messenger.tamper=9;
            if(i==14)Messenger.tamper=10;
            startReturn(a,A);
            if(i==15)space(x,1);
            if(i==16)x.root.children[2]=mark("different",false);
            if(i==17)tree(x,mark("X",false),mark("x",false));
            Handler.advance(501);
            if(i==18)tree(x,mark("X",true),mark("x",false));
            if(i==19)tree(x,mark("X",false),mark("x",false));
            Handler.advance(2499);
            AccessibilityNodeInfo left=mark("X",false),right=mark("x",false);
            if(i!=20)tree(x,left,right);
            if(i==21)tree(x,left);
            if(i==22)tree(x,left,right,mark("extra",false));
            if(i==23)left.enabled=false;
            if(i==24)left.action=false;
            if(i==25)right.visible=false;
            if(i==26)space(x,1);
            Handler.advance(2001);
            if(i==20)tree(x,left,right); // late switch must never reopen a held window
            if(i==27)space(x,0);
            if(i==28)tree(x,right);
            if(i==29)space(x,1);
            Handler.advance(500);
            tree(x,left,right);
            if(i==30)lab.cancelTap();
            if(i==31)x.focus(false);
            if(i==32)x.token=new android.os.Binder();
            if(i==33)b.task.info.numActivities=2;
            if(i==34)DualWatch.paused(a.guest);
            if(i==35)assert lab.take(A.target.getAction())==null;
            if(i==36)SystemClock.now+=1900;
            if(i==37)Messenger.change=()->space(x,1);
            if(i==38)Messenger.change=()->left.action=false;
            if(i==39)Messenger.delayCommit=true;
            if(i==40)left.refreshHook=()->left.visible=false;
            if(i==41)left.refreshHook=()->x.focus(false);
            Handler.advance(2300);
            if(i==39)Messenger.commit.run();
            Handler.advance(15000);
            x.token=old;x.focus(true);b.task.info.numActivities=1;
            Messenger.tamper=0;Messenger.change=null;Messenger.delayCommit=false;
            endSeries(a);assert AccessibilityNodeInfo.total==count:i;
            chatResult(ref,"不重试");assert field("reading")==null:i;
        }
        Handler.advance(46000);assert AccessibilityNodeInfo.total==count;
        Handler.simulated=false;reset();
        System.out.println("PASS manual return: 8 action cases including A/B at 7000ms, fresh commit scan, 9/11 s states, false/throw/no-change/wrong/unstable/replay, 2 unchanged zero-click controls, 42 negative cases, cancellation, wrong icon, expiry, no delayed action");
    }

    static boolean enable(int user,Object ref)throws Exception{
        Method m=TabLab.class.getDeclaredMethod("enableDesktop",Context.class,int.class,android.os.IBinder.class);
        m.setAccessible(true);return (boolean)m.invoke(lab,PinTest.host,user,ref);
    }
    static void disable()throws Exception{
        Method m=TabLab.class.getDeclaredMethod("disableDesktop",String.class);
        m.setAccessible(true);m.invoke(lab,"本人已关闭");
    }
    static void last(Pair p,String... parts)throws Exception{
        Object r=((Object[])field("recent"))[p.index];
        assert r!=null;
        Method m=r.getClass().getDeclaredMethod("getText");m.setAccessible(true);
        String report=(String)m.invoke(r);
        for(String part:parts)assert report.contains(part):report;
        assert !report.contains("synthetic") && !report.contains("hatch-");
    }
    static void desktopStart(Pair p)throws Exception{
        assert field("desktop")!=null && field("trial")==null;
        p.guest.window.decor.queries.clear();
        assert PinTest.start((p==a?A:B).target).finished;
        DualWatch.event(p.guest,2);Handler.advance(0);
    }
    static void home(Pair p)throws Exception{
        endSeries(p);
        assert p.guest.window.callback==p.guest.window.base;
        assert field("trial")==null && field("reading")==null;
    }
    static void panel(String state) throws Exception {
        Object value=call("setupState",0);
        assert value.toString().equals(state):value+" instead of "+state;
    }
    static void setup(View x,View y) throws Exception {
        reset();
        int before=AccessibilityNodeInfo.total;
        tree(x,mark("X",true),mark("x",false),mark("z",false));
        arm(10);tap(a,A);panel("RETRY");
        assert field("sampleIssue").toString().contains("数量");
        reset();
        for (int i=0;i<5;i++) {
            boolean first=i==0||i==2;
            View v=i%2==0?x:y;
            tree(v,mark("X",first),mark("x",!first));
            if(i==1) {
                v.root.children[0].unknown=false;
                arm(11);tap(b,B);panel("RETRY");
                assert field("sampleIssue").toString().contains("前后不一致");
                Method discard=TabLab.class.getDeclaredMethod("discardSample");
                discard.setAccessible(true);discard.invoke(lab);
                v.root.children[0].unknown=true;
            }
            if(i==2) {
                android.os.IBinder original=v.token;
                v.token=new android.os.Binder();
                arm(12);tap(a,A);panel("RETRY");
                assert field("sampleIssue").toString().contains("窗口");
                Method discard=TabLab.class.getDeclaredMethod("discardSample");
                discard.setAccessible(true);discard.invoke(lab);
                v.token=original;
            }
            if(i==4) v.root.children[0].action=false;
            arm(10+i);panel("BUSY");
            if(i%2==0)tap(a,A);else tap(b,B);
            if(i==4) {
                panel("RETRY");
                assert field("sampleIssue").toString().contains("第 5 步");
                Object fourth=field("prior");
                Method discard=TabLab.class.getDeclaredMethod("discardSample");
                discard.setAccessible(true);discard.invoke(lab);
                panel("START");
                assert fourth==field("prior") && (int)field("step")==4;
                tree(x,mark("X",false),mark("x",true));
                arm(14);tap(a,A);
                panel("RECORD");
                assert !enable(7,fourth) && !Boolean.TRUE.equals(call("arm",14));
                Object sample=field("sample");
                B.enabled=false;panel("PINS");B.enabled=true;
                assert sample==field("sample") && fourth==field("prior");
                DualWatch.event(b.guest,2);panel("TASKS");DualWatch.event(b.guest,3);
                assert field("sample")==sample;
            }
            panel("RECORD");
            compare(i,true);
            panel(i==4?"READY":"START");
        }
        assert field("desktop")==null;
        Object ref=field("prior");
        arm(20);tap(a,A);panel("REVIEW");assert !enable(7,ref);
        assert landing(7,2);panel("READY");
        assert enable(7,ref);panel("ON");disable();panel("READY");
        assert field("prior")==ref && before==AccessibilityNodeInfo.total;
        System.out.println("PASS setup: pending 4/5, retry only fifth, pin and task unavailable, review, separate consent, no actions");
    }
    static Object recent(Pair pair,String label) throws Exception {
        Object r=((Object[])field("recent"))[pair.index];
        Method m=r.getClass().getDeclaredMethod("label",int.class);m.setAccessible(true);
        String value=(String)m.invoke(r,pair.index);
        assert value.contains(label):value;
        return r;
    }
    static boolean check(Pair pair,Object seen,int choice) throws Exception {
        Method m=TabLab.class.getDeclaredMethod("checkResult",int.class,seen.getClass(),int.class);
        m.setAccessible(true);return (boolean)m.invoke(lab,pair.index,seen,choice);
    }
    static void desktop(View x,View y)throws Exception{
        Handler.simulated=true;int n=AccessibilityNodeInfo.total;
        setup(x,y);
        prepare(x,y,true);assert !enable(7,field("prior"));panel("INVALID");
        assert field("priorIssue").toString().contains("第 1 步");
        prepare(x,y,false);Object ref=field("prior");
        assert !enable(8,ref) && !enable(7,new android.os.Binder());
        tree(x,mark("X",false),mark("x",false));
        tap(a,A);assert n==AccessibilityNodeInfo.total;
        assert enable(7,ref);Object session=field("desktop");
        assert session!=null && !enable(7,ref) && !approve(0,ref) && !approve(2,ref);
        assert !Boolean.TRUE.equals(call("arm",24)) && lab.take("old-icon")==null;
        DualWatch.event(a.guest,2);Handler.advance(9000);DualWatch.event(a.guest,3);
        assert n==AccessibilityNodeInfo.total && field("trial")==null;
        // A/B/A/B without another management visit. Vary the first ready instant.
        int[] transition={0,0,3000,500,1000,4001,6000,0,0,0,0,0};
        int[] expected={2000,2000,5000,3000,3000,7000,8000,2000,2000,2000,2000,2000};
        for(int j=0;j<transition.length;j++){
            Pair p=j%2==0?a:b;View v=p.guest.window.decor;
            AccessibilityNodeInfo l=mark("X",false),r=mark("x",false);
            AccessibilityNodeInfo target=p==a?l:r;
            target.mode=j==8?1:j==9?2:0;
            if(j==3)tree(v,mark("unknown",false));
            else if(j==4)tree(v);
            else if(transition[j]>0)space(v,p.index);
            else tree(v,r,l);
            long start=SystemClock.now;
            desktopStart(p);
            if(transition[j]>0){
                Handler.advance(transition[j]-1);
                tree(v,l,r);
            }
            Handler.advance(start+expected[j]-1-SystemClock.now);
            assert AccessibilityNodeInfo.total==n:j;
            Handler.advance(1);
            assert target.clicks==1 && AccessibilityNodeInfo.total==n+1:j+" "+v.queries;
            n++;
            if(j<7||j==11)space(v,p.index);
            if(j==10)space(v,1-p.index);
            if(j==11)Messenger.commit.run();
            Handler.advance(14000);home(p);
            assert field("desktop")==session && field("prior")==ref && AccessibilityNodeInfo.total==n;
            last(p,j==8?"返回 false":j==9?"动作异常":"返回 true",j<7?"两次信号与目标一致":"目标未确认");
            if(j==2||j==5||j==6)last(p,"先见目标，再见两项");
            if(j==3||j==4)last(p,"初帧等待","起始两项","7 次观察","计划 3000ms 发起");
            Object result=recent(p,j<7?"自动到达":"未知");
            if(j==3||j==4) {
                assert !check(p,result,-1) && !check(p==a?b:a,result,1);
                assert check(p,result,p.index+1);
                assert !check(p,result,0);
                recent(p,"目视目标 "+"AB".charAt(p.index));
                last(p,"目视 · 目标 "+"AB".charAt(p.index));
            }
            if(j==0) {
                assert check(p,result,0);
                recent(p,"未知 · 目视主聊天");
            }
        }
        for(Pair p:new Pair[]{a,b}){
            space(p.guest.window.decor,p.index);
            desktopStart(p);Handler.advance(9000);home(p);
            last(p,"原目标保持选中","零点击");
            recent(p,"原页保持");
            assert AccessibilityNodeInfo.total==n;
        }
        Object held=recent(a,"原页保持");
        disable();panel("READY");assert enable(7,ref);session=field("desktop");
        assert held==recent(a,"原页保持");
        for(int i=0;i<34;i++){
            AccessibilityNodeInfo l=mark("X",false),r=mark("x",false);
            tree(x,l,r);
            android.os.IBinder token=x.token;
            if(i==0)space(x,1);
            if(i==1)tree(x,l);
            if(i==2)tree(x,mark("Other",true));
            if(i==3)tree(x,l,r,l);
            if(i==4)tree(x,l,r,mark("extra",false));
            if(i==5)l.enabled=false;
            if(i==6)r.action=false;
            if(i==7)l.clickable=false;
            if(i==8)l.visible=false;
            if(i==9)space(x,0);
            if(i==10)tree(x);
            if(i==11)Messenger.tamper=14;
            if(i==12)Messenger.tamper=15;
            if(i==13)Messenger.tamper=10;
            if(i==14)Messenger.tamper=9;
            if(i==15)Messenger.delayCommit=true;
            if(i==16)Messenger.change=()->space(x,1);
            if(i==17)l.refreshHook=()->l.enabled=false;
            if(i==18)space(x,0);
            if(i==19)space(x,0);
            if(i==20)space(x,0);
            if(i==21)space(x,0);
            if(i==22)space(x,0);
            desktopStart(a);
            Handler.advance(501);
            if(i==9)space(x,1);
            if(i==10){Handler.advance(599);tree(x,l,r);}
            if(i==18)x.root.children[2]=mark("other",false);
            if(i==19)tree(x,l);
            if(i==20||i==21){
                int delivered=a.guest.window.forwarded;
                assert (i==20?a.guest.window.callback.dispatchTouchEvent(new android.view.MotionEvent())
                    :a.guest.window.callback.dispatchKeyEvent(new android.view.KeyEvent()));
                assert a.guest.window.forwarded==delivered+1;
                tree(x,l,r);
            }
            if(i==22){Handler.advance(6000);tree(x,l,r);}
            if(i==23)x.focus(false);
            if(i==24)DualWatch.paused(a.guest);
            if(i==25)assert lab.take(A.target.getAction())==null;
            if(i==26)assert lab.take(B.target.getAction())==null;
            if(i==27)lab.cancelTap();
            if(i==28){disable();assert field("desktop")==null;}
            if(i==29)x.token=new android.os.Binder();
            if(i==30)SystemClock.now+=2000;
            if(i==31)tree(x,l);
            if(i==32)space(x,1);
            if(i==33)Messenger.change=()->a.guest.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
            if(i==15){Handler.advance(2200);Messenger.commit.run();}
            Handler.advance(17000);Messenger.tamper=0;Messenger.delayCommit=false;Messenger.change=null;
            x.token=token;x.focus(true);home(a);
            assert n==AccessibilityNodeInfo.total:i;
            if(i==20||i==21||i==33)last(a,"用户操作");
            recent(a,"未知");
            assert !check(a,held,1);
            if(i==28||i==29){
                assert field("desktop")==null;
                tap(a,A);assert n==AccessibilityNodeInfo.total && enable(7,ref);
            }
        }
        // A delayed message from the previous restore cannot complete a new grant.
        tree(x,mark("X",false),mark("x",false));Messenger.delayTab=true;
        desktopStart(a);Messenger.delayTab=false;Runnable stale=Messenger.tabReply;
        Handler.advance(1000);home(a);assert AccessibilityNodeInfo.total==n;
        desktopStart(a);stale.run();Handler.advance(2000);space(x,0);Handler.advance(8000);home(a);
        n++;assert AccessibilityNodeInfo.total==n;
        // Home before action cancels only this restoration. No extra consent required next time.
        tree(x,mark("X",false),mark("x",false));desktopStart(a);Handler.advance(504);
        DualWatch.paused(a.guest);home(a);Handler.advance(12000);assert AccessibilityNodeInfo.total==n;
        desktopStart(a);Handler.advance(2000);space(x,0);Handler.advance(8000);home(a);
        n++;assert AccessibilityNodeInfo.total==n;
        android.os.IBinder peerWindow=y.token;
        y.token=new android.os.Binder();tree(x,mark("X",false),mark("x",false));
        desktopStart(a);Handler.advance(17000);home(a);
        assert field("desktop")==null && n==AccessibilityNodeInfo.total;
        y.token=peerWindow;assert enable(7,ref);
        B.enabled=false;assert lab.take(A.target.getAction())==null && field("desktop")==null;
        B.enabled=true;assert enable(7,ref);
        lab.invalidated(b.binding);assert field("desktop")==null && field("prior")==null;
        prepare(x,y,false);assert enable(7,field("prior"));lab.selectedUser(8);
        assert field("desktop")==null && field("prior")==null;
        prepare(x,y,false);assert enable(7,field("prior"));reset();
        assert field("desktop")==null;
        Handler.advance(60000);assert AccessibilityNodeInfo.total==n;Handler.simulated=false;
        System.out.println("PASS desktop: one consent A/B/A/B, 12 timing/outcome cases, 2 held-target zero-action controls, 34 vetoes, original touch/key delivered, stale reply, Home and next launch, disable, mutual exclusion, pin/owner/user/reference loss");
    }

    static void rounds(View x,View y) throws Exception {
        reset();assert !Boolean.TRUE.equals(call("arm",20));
        AccessibilityNodeInfo first=item("X",true,true),second=item("x",false,false);
        first.name=null;second.name=" ";
        AccessibilityNodeInfo leaf=new AccessibilityNodeInfo();
        leaf.parent=first;leaf.name="synthetic";first.children=new AccessibilityNodeInfo[]{leaf};
        tree(x,first,second);
        arm(0);tap(a,A);result("无法排除重名");assert field("pending")==null;
        assert !Boolean.TRUE.equals(call("arm",11));
        arm(10);tap(b,B);compare(0,false,"未知");
        arm(10);SystemClock.now+=45001;tap(a,A);compare(0,false,"未知");
        arm(10);tap(a,A);assert !Boolean.TRUE.equals(call("arm",10));
        compare(0,true,"首次参考","选中  1 / 1 / 0 / 0","子项有 1","明确未选  1 / 1 / 1 / 0");
        Object base=field("prior");
        assert !Boolean.TRUE.equals(call("arm",10));
        assert !Boolean.TRUE.equals(call("arm",12));
        assert !Boolean.TRUE.equals(call("arm",0));
        tree(y,first,second);arm(11);tap(b,B);compare(1,false,"不符");
        assert base==field("prior");
        tree(y,item("X",true,true),item("Y",false,false));arm(11);tap(b,B);compare(1,false,"集合不符");
        tree(y,item("X",true,true),item("X",false,false));arm(11);tap(b,B);compare(1,false,"冲突");
        tree(y,item("X",true,true),item("x",true,false));arm(11);tap(b,B);compare(1,false,"多选");
        tree(y,item("X",true,true),item("z",false,true));arm(11);tap(b,B);compare(1,false,"冲突");
        tree(y,item("X",false,true),item("x",false,false));arm(11);tap(b,B);compare(1,false,"未知");
        tree(y,item("x",true,false));arm(11);tap(b,B);compare(1,false,"未知");
        tree(y,item("X",false,true),item("x",true,false),item("",false,true));
        arm(11);tap(b,B);compare(1,false,"未知");
        tree(y,item("X",false,true),item("x",true,false),null);
        arm(11);tap(b,B);compare(1,false,"未知");assert !y.root.open;
        assert base==field("prior");
        AccessibilityNodeInfo peer=item("X",false,true),target=item("x",true,false);
        peer.unknown=true;peer.name=null;target.name=null;
        AccessibilityNodeInfo sensitive=new AccessibilityNodeInfo();
        sensitive.parent=peer;sensitive.sensitive=sensitive.forbidDescription=true;
        peer.children=new AccessibilityNodeInfo[]{sensitive};
        tree(y,target,peer);
        Messenger.delayTab=true;arm(11);tap(b,B);compare(1,false,"未知");
        Messenger.delayTab=false;
        arm(11);Messenger.tabReply.run();assert field("sample")==null;
        tap(b,B);compare(1,true,"匹配","状态未知  1 / 1 / 1 / 1","未知 1");
        tree(x,target,peer);arm(12);tap(a,A);compare(2,false,"不符");
        tree(x,second,first);arm(12);tap(a,A);compare(2,true,"匹配，集合相同，A 两次一致");
        tree(y,peer,target);arm(13);tap(b,B);compare(3,true,"匹配，集合相同，B 两次一致");
        assert !Boolean.TRUE.equals(call("arm",21));
        assert !Boolean.TRUE.equals(call("arm",24));
        arm(14);tap(b,B);compare(4,false,"未知");
        arm(14);tap(a,A);compare(4,false,"不符");
        tree(x,peer,target);arm(14);tap(a,A);compare(4,true,"匹配，集合相同，A 任务选中项与 B 一致");
        assert !Boolean.TRUE.equals(call("arm",14));
        series(x,y);
        chat(x,y);
        reset();assert field("reading")==null && !Boolean.TRUE.equals(call("arm",20));
        tree(x,item("X",true,true),item("x",false,false));arm(10);tap(a,A);
        assert field("sample")!=null;assert field("pending")==null;
        b.task.info.numActivities=2;assert !Boolean.TRUE.equals(call("record",0));
        assert field("sample")==null && field("prior")==null;
        b.task.info.numActivities=1;
        arm(10);tap(a,A);compare(0,true,"首次参考");
        assert !Boolean.TRUE.equals(call("armWrong",11));
        assert field("prior")==null;
        System.out.println("PASS isolated comparison: wrong order/replay, manual commit, missing description, child privacy, mixed selection, timeout, stale reply, empty/duplicate, partial, mismatch, reordered case-sensitive A1-B1-A2-B2, cross A to B, peer/user invalidation, no digest IPC");
    }
    public static void main(String[] args) throws Exception {
        PinTest.slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field slots=DualLab.class.getDeclaredField("slots");slots.setAccessible(true);
        PinTest.slots=(Object[])slots.get(null);
        a=new Pair(0,41); b=new Pair(1,42); A=a.pin(); B=b.pin();
        View x=a.guest.window.decor, y=b.guest.window.decor;
        AccessibilityNodeInfo chat=new AccessibilityNodeInfo();
        chat.scroll=true;
        AccessibilityNodeInfo unrelated=new AccessibilityNodeInfo();
        unrelated.forbidDescription=true;unrelated.clickable=true;unrelated.tag="private";
        x.root.group=new AccessibilityNodeInfo.CollectionInfo();
        tree(x,chat,unrelated,item("X",true,true),item("x",false,false));
        tree(y,item("x",true,false),item("X",false,true));
        assert DualLab.INSTANCE.tabPair(PinTest.host,8,-1)==null;
        tap(a,A); assert x.root.queries==0;
        arm(0);tap(b,B);tap(a,A);assert x.root.queries+y.root.queries==0;
        arm(0);SystemClock.now+=46000;tap(a,A);assert x.root.queries==0;
        arm(0);tap(a,A);result("待目视确认");assert !x.root.open;
        arm(2);tap(a,A);result("A 未标定");
        arm(0);tap(a,A);call("accept",0);result("已手动标定 A");
        tree(y,item("X",true,true));
        arm(1);tap(b,B);result("与另一目标冲突");assert field("pending")==null;
        tree(y,item("x",true,false),item("X",false,true));
        arm(1);tap(b,B);call("accept",0);result("已手动标定 B");
        arm(2);tap(a,A); result("A 唯一匹配，选中是","B 唯一匹配，选中否，可点击是，点击动作否","账号未核实");
        arm(3);tap(b,B); result("B 唯一匹配，选中是","A 唯一匹配，选中否，可点击是，点击动作是");
        x.focus=false;arm(2);assert PinTest.start(A.target).finished;DualWatch.event(a.guest,2);
        x.focus=true;x.frame.run();DualWatch.event(a.guest,3);result("扩展 1，资源 1","A 唯一匹配");
        x.root.children[2].name="syntheticChanged";
        arm(2);tap(a,A);result("有冲突");
        tree(x,item("x",true,false));arm(2);tap(a,A);result("A 未读到","B 唯一匹配，选中是");
        tree(x,item("X",true,true),item("X",false,false));arm(2);tap(a,A);result("有冲突");
        tree(x,item("X",true,true),item("z",false,true));arm(2);tap(a,A);result("有冲突");
        tree(x,item("X",true,true),item("x",true,false));arm(2);tap(a,A);result("有冲突");
        tree(x,unrelated);arm(2);tap(a,A);result("可读标记 0","未知");
        tree(x,item("X",false,true));arm(0);tap(a,A);result("无唯一选中项");
        x.root.children[0].window=2;arm(2);tap(a,A);result("结果未知");assert !x.root.open;
        x.focus=false;arm(2);tap(a,A);int before=x.root.queries;
        x.focus=true;x.frame.run();assert x.root.queries==before;
        x.focus=false;arm(2);assert PinTest.start(A.target).finished;DualWatch.event(a.guest,2);
        DualWatch.paused(a.guest);x.focus=true;x.frame.run();DualWatch.event(a.guest,3);
        assert x.root.queries==before;
        arm(2);b.task.info.numActivities=2;tap(a,A);assert x.root.queries==before;
        b.task.info.numActivities=1;
        experiments(x,y);
        manualReturn(x,y);
        desktop(x,y);
        rounds(x,y);before=x.root.queries;
        arm(10);tap(a,A);compare(0,true,"首次参考");before=x.root.queries;
        arm(11);DualWatch.event(b.guest,4);
        assert field("trial")==null && field("prior")==null && field("sample")==null;
        tap(a,A);assert x.root.queries==before;
        assert !Boolean.TRUE.equals(call("arm",2));
        System.out.println("PASS tabs: manual confirmation, tag case/order, checked/selected, capability, conflict, unknown, focus, timeout, task loss, wrong slot/user");
    }
}
