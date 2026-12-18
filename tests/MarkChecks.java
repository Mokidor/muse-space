package top.niunaijun.blackboxa.view.main;

import android.os.Handler;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.Certificate;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import top.niunaijun.blackbox.DualWatch;
import top.niunaijun.blackbox.MarkKey;
import static top.niunaijun.blackboxa.view.main.PinTest.*;

/** Three separate JVMs, real app code, synthetic tags. The test-only keystore models
 * availability and per-alias separation; it cannot test the Android provider. */
public class MarkChecks {
    static class ProviderMock extends Provider {
        ProviderMock(){super("TestAndroidStore","1.0","test only");
            put("KeyStore.AndroidKeyStore",Store.class.getName());}
    }
    public static class Store extends KeyStoreSpi {
        static boolean unavailable;
        static int coldKeyCost;
        static final Set<String> deleted=new HashSet<>();
        public Key engineGetKey(String alias,char[] password){
            if(!engineContainsAlias(alias))return null;
            // Charge the first guest lookup to the calling thread. In a
            // worker the executor already models this latency in parallel.
            if(coldKeyCost>0 && StackWalker.getInstance().walk(frames->frames.anyMatch(
                    f->f.getClassName().endsWith("TabProbe$ColdRun")))){
                if(!android.os.AsyncTask.worker)android.os.SystemClock.now+=coldKeyCost;
                coldKeyCost=0;
            }
            try {return new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(
                ("test-only/"+alias).getBytes(java.nio.charset.StandardCharsets.UTF_8)),"HmacSHA256");}
            catch(Exception e){throw new AssertionError(e);}
        }
        public boolean engineContainsAlias(String alias){return !unavailable&&!deleted.contains(alias);}
        public void engineDeleteEntry(String alias){deleted.add(alias);}
        public Certificate[] engineGetCertificateChain(String a){throw new AssertionError();}
        public Certificate engineGetCertificate(String a){throw new AssertionError();}
        public Date engineGetCreationDate(String a){throw new AssertionError();}
        public void engineSetKeyEntry(String a,Key k,char[] p,Certificate[] c){throw new AssertionError();}
        public void engineSetKeyEntry(String a,byte[] k,Certificate[] c){throw new AssertionError();}
        public void engineSetCertificateEntry(String a,Certificate c){throw new AssertionError();}
        public Enumeration<String> engineAliases(){throw new AssertionError();}
        public int engineSize(){throw new AssertionError();}
        public boolean engineIsKeyEntry(String a){return true;}
        public boolean engineIsCertificateEntry(String a){return false;}
        public String engineGetCertificateAlias(Certificate c){throw new AssertionError();}
        public void engineStore(java.io.OutputStream o,char[] p){throw new AssertionError();}
        public void engineLoad(java.io.InputStream i,char[] p){}
    }

    static final String X="synthetic-ID-a",Y="synthetic-ID-A";
    static Object field(String name)throws Exception {
        Field f=MarkerLab.class.getDeclaredField(name);f.setAccessible(true);return f.get(null);
    }
    static void result(int i,String... expected)throws Exception {
        String value=((String[])field("results"))[i];
        for(String s:expected)assert value.contains(s):value+" expected "+s;
        assert !value.contains("synthetic")&&!value.contains("hatch-")&&!value.contains("private");
        assert AccessibilityNodeInfo.total==0;
    }
    static AccessibilityNodeInfo item(String tag,boolean on){
        AccessibilityNodeInfo n=TabChecks.mark(tag,on);n.resource=n.tag;return n;
    }
    static void tree(View v,String x,String y,int chosen){
        AccessibilityNodeInfo unrelated=new AccessibilityNodeInfo();
        unrelated.forbidDescription=true;unrelated.tag="private";unrelated.clickable=true;
        TabChecks.tree(v,unrelated,item(x,chosen==0),item(y,chosen==1));
    }
    static AccessibilityNodeInfo page(){
        AccessibilityNodeInfo node=item("view",false);
        node.clickable=false;node.action=false;
        node.forbidDescription=true; // Content container text is out of scope.
        node.children=new AccessibilityNodeInfo[]{null};
        return node;
    }
    static void reject(Pair a,String reason,AccessibilityNodeInfo... nodes)throws Exception {
        TabChecks.tree(a.guest.window.decor,nodes);
        visit(a,true,0);result(0,reason,"停止");
        assert field("draft")==null && !Files.exists(ref());
    }
    static void pageCases(Pair a,Pair b)throws Exception {
        setup();
        View x=a.guest.window.decor,y=b.guest.window.decor;
        AccessibilityNodeInfo left=item(X,true),right=item(Y,false);
        reject(a,"未知额外项",left,item("other",false),right);
        reject(a,"未知额外项",left,item("View",false),right);
        reject(a,"未知额外项",left,page(),right,item("z",false));
        reject(a,"保留字冲突",left,page());
        reject(a,"已选中",item("view",true),right);
        reject(a,"可交互",left,item("view",false));
        reject(a,"保留字重复",page(),left,right,page());
        reject(a,"保留字重复",page(),item("view",true),right);
        reject(a,"标记重复",left,page(),item(X,false));
        reject(a,"多项选中",left,page(),item(Y,true));
        reject(a,"缺少对应选中项",item(X,false),page(),right);
        reject(a,"登记缺少选中项",item(X,false),right);
        reject(a,"标签不足",left);
        for(int j=0;j<13;j++){
            AccessibilityNodeInfo root=page();
            if(j==0)root.selected=true;
            if(j==1)root.checked=true;
            if(j==2)root.clickable=true;
            if(j==3)root.action=true;
            if(j==4)root.unknown=false;
            if(j==5)root.enabled=false;
            if(j==6)root.resource=null;
            if(j==7)root.tag=null;
            if(j==8)root.tag="hatch-space-tab-View";
            if(j==9)root.longPress=true;
            if(j==10)root.focusable=true;
            if(j==11)root.scroll=true;
            if(j==12)root.custom=true;
            reject(a,j>=6 && j<=8?"双来源":j==3||j==12?"声明动作":"保留字冲突",left,root,right);
        }
        AccessibilityNodeInfo weak=item(Y,false);weak.action=false;
        reject(a,"操作能力不符",left,page(),weak);
        right.name="repeat";left.name="REPEAT";
        reject(a,"标签重名",left,page(),right);right.name=null;left.name=null;
        for(int j=6;j<=10;j++){
            TabChecks.tree(x,left,page(),right);visit(a,true,j);
            result(0,"有变化","第2帧");assert field("draft")==null;
        }
        for(int j=1;j<=8;j++){
            android.os.Messenger.markTamper=j;
            tree(x,X,Y,0);visit(a,true,0);
            result(0,new String[]{"","请求凭据","恢复代次","回包进程","回包实例","选中索引","操作能力矛盾","标签数不符","回包标记重复"}[j]);
            assert field("draft")==null;
        }
        android.os.Messenger.markTamper=0;
        b.task.info.numActivities=2;
        tree(x,X,Y,0);visit(a,true,0);result(0,"两个原任务");assert field("draft")==null;
        b.task.info.numActivities=1;
        // Replace a binding with a new object referencing the same process, document and instance.
        replacement=new DualBinding(0,a.state,a.binding.key,a.binding.proxy,a.binding.icon,a.binding.action);
        tree(x,X,Y,0);visit(a,true,11);result(0,"绑定对象已替换");assert field("draft")==null;
        slot.getMethod("setBinding",DualBinding.class).invoke(a.s,a.binding);
        for(int pos=0;pos<3;pos++){
            ArrayList<AccessibilityNodeInfo> row=new ArrayList<>(List.of(left,right));
            row.add(pos,page()); // Vary only the page position, never the baseline A/B order.
            TabChecks.tree(x,row.toArray(new AccessibilityNodeInfo[0]));visit(a,true,0);
            result(0,"已采样","总3 页候选1 标签2 选1","可点1 动作1","双来源3/3");
            assert field("draft")!=null && !Files.exists(ref());
        }
        TabChecks.tree(y,item(Y,true),page(),item(X,false));
        visit(b,true,0);result(1,"已采样","页候选1");
        Object d=field("draft");
        Method save=MarkerLab.class.getDeclaredMethod("save",android.content.Context.class,int.class,d.getClass());
        save.setAccessible(true);save.invoke(MarkerLab.INSTANCE,host,7,d);
        TabChecks.tree(x,right,page(),left);visit(a,false,0);
        result(0,"顺序变","选中标记 A","A 不可点","B 可点有动作");
        TabChecks.tree(y,item(X,false),item(Y,true),page());visit(b,false,0);
        result(1,"选中标记 B","A 可点有动作","B 不可点");
        assert TabChecks.field("desktop")==null && TabChecks.field("prior")==null;
        System.out.println("PASS mt21: A/B passive root at all positions, strict dual sources, reserved-key conflict, unknown third, duplicate, selection, interaction, stability, stale pair, 8 reply vetoes, zero clicks");
    }
    static DualBinding replacement;
    static void visit(Pair p,boolean enroll,int scenario)throws Exception {
        int before=android.content.Context.am.moved.size();
        DualLab.INSTANCE.visitMarks(host,7,p.index,enroll,()->true);
        assert android.content.Context.am.moved.size()==before+1;
        DualWatch.event(p.guest,2);
        Handler.advance(1100);
        View v=p.guest.window.decor;
        if(scenario==1)tree(v,X,Y,1);
        if(scenario==2)p.guest.window.callback.dispatchTouchEvent(new android.view.MotionEvent());
        if(scenario==3)v.focus(false);
        if(scenario==4)v.token=new android.os.Binder();
        if(scenario==5)DualWatch.paused(p.guest);
        if(scenario==6)TabChecks.tree(v,item(X,true),item(Y,false));
        if(scenario==7)TabChecks.tree(v,page(),item(X,true),item(Y,false));
        if(scenario==8)TabChecks.tree(v,item(Y,false),page(),item(X,true));
        if(scenario==9)TabChecks.tree(v,item(X,false),page(),item(Y,true));
        if(scenario==10)v.root.children[2].unknown=false;
        if(scenario==11)slot.getMethod("setBinding",DualBinding.class).invoke(p.s,replacement);
        Handler.advance(5400);
        assert !v.root.open && p.guest.window.callback==p.guest.window.base;
        v.focus(true);DualWatch.event(p.guest,3);
        assert AccessibilityNodeInfo.total==0 && field("ticket")==null;
    }
    static Path ref()throws Exception {
        return host.getNoBackupFilesDir().toPath().resolve("mt20-"+DualLedger.scope(7,false));
    }
    static void setup(){
        Security.insertProviderAt(new ProviderMock(),1);
        Handler.simulated=true;
    }
    static void provision(Pair a,Pair b)throws Exception {
        setup();
        View x=a.guest.window.decor,y=b.guest.window.decor;
        assert !Files.exists(ref());
        tree(x,X,Y,0);visit(a,true,0);result(0,"待本人核对");
        assert !Files.exists(ref());
        tree(y,Y,X,1);visit(b,true,0);result(1,"不符");
        tree(y,Y,X,0);visit(b,true,0);result(1,"待本人核对");
        assert !Files.exists(ref());
        Object draft=field("draft");
        Method save=MarkerLab.class.getDeclaredMethod("save",android.content.Context.class,int.class,draft.getClass());
        save.setAccessible(true);save.invoke(MarkerLab.INSTANCE,host,7,draft);
        byte[] bytes=Files.readAllBytes(ref());
        assert bytes.length==133;
        String check=new String(bytes,java.nio.charset.StandardCharsets.ISO_8859_1);
        assert !check.contains(X)&&!check.contains(Y)&&!check.contains("hatch-space")&&!check.contains(a.binding.id);
        tree(x,Y,X,1);visit(a,false,0);result(0,"同一客体会话","顺序变","选中标记 A");
    }
    public static void main(String[] args)throws Exception {
        slot=Class.forName(DualLab.class.getName()+"$Slot");
        Field f=DualLab.class.getDeclaredField("slots");f.setAccessible(true);
        slots=(Object[])f.get(null);
        Pair a=new Pair(0,41),b=new Pair(1,42);a.pin();b.pin();
        View v=a.guest.window.decor;
        if(args[0].equals("page")){pageCases(a,b);return;}
        if(args[0].equals("seed")){
            provision(a,b);
            System.out.println("PASS marks: A/B selection, same selection veto, pre-confirmation memory only, reordering, no raw values");
            return;
        }
        setup();
        if(args[0].equals("restart")){
            tree(v,X,Y,1);visit(a,false,0);result(0,"同次开机","客体会话变化","顺序同","选中标记 B");
            tree(v,Y,X,-1);visit(a,false,0);result(0,"顺序变","无选中");
            tree(v,"1","2",0);visit(a,false,0);result(0,"不齐","后缀数字");
            tree(v,"e\u0301","é",0);visit(a,false,0);result(0,"不齐");
            tree(v,"1","\ud800",0);visit(a,false,0);result(0,"查询不可用");
            tree(v,X,"synthetic-ID-z",0);visit(a,false,0);result(0,"不齐");
            tree(v,X,X,0);visit(a,false,0);result(0,"歧义");
            tree(v,X,Y,0);v.root.children[1].resource=null;visit(a,false,0);result(0,"双来源");
            tree(v,X,Y,0);v.root.children[1].name="duplicate";v.root.children[2].name="DUPLICATE";
            visit(a,false,0);result(0,"歧义");
            TabChecks.tree(v,item(Y,false),item("extra",true),item(X,false));
            visit(a,false,0);result(0,"未知额外项","已停止");
            for(int i=1;i<=5;i++){
                tree(v,X,Y,0);visit(a,false,i);result(0,i==1?"有变化":"中断");
            }
            Store.unavailable=true;tree(v,X,Y,0);visit(a,false,0);result(0,"密钥无效");
            Store.unavailable=false;
            byte[] original=Files.readAllBytes(ref());byte[] copy=original.clone();copy[1]^=1;
            Files.write(ref(),copy);visit(a,false,0);result(0,"无效");Files.write(ref(),original);
            String own=DualLedger.scope(7,false).toString(),other=DualLedger.scope(8,true).toString();
            assert !Arrays.equals(MarkKey.mac(MarkKey.derive(own,"tags"),"marker",X.getBytes()),
                    MarkKey.mac(MarkKey.derive(other,"tags"),"marker",X.getBytes()));
            System.out.println("PASS marks: new JVM, case, missing, duplicate, conflict, extra, drift, input/focus/window/pause, keystore loss, tamper, scope separation");
        }else{
            Settings.Global.count++;
            tree(v,Y,X,1);visit(a,false,0);result(0,"跨重启","顺序变","选中标记 A");
            // Identical UI after a hypothetical account change is indistinguishable. No grant.
            tree(v,Y,X,1);visit(a,false,0);result(0,"选中标记 A");
            assert TabChecks.field("desktop")==null && TabChecks.field("prior")==null;
            MarkerLab.INSTANCE.revoke(host,7);
            assert !Files.exists(ref())&&Store.deleted.contains(MarkKey.alias(DualLedger.scope(7,false).toString()));
            System.out.println("PASS marks: simulated boot change, indistinguishable UI grants nothing, revoke removes file and key");
        }
    }
}
