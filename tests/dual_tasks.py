"""Exercise the actual Java state machine and launcher guards on a JVM without device data."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
import re
root = Path(__file__).resolve().parents[1]
core = root/'Bcore/src/main/java/top/niunaijun/blackbox'
app = root/'app/src/main/java/top/niunaijun/blackboxa/view/main'
with TemporaryDirectory() as tmp:
    d = Path(tmp)
    def stub(name, content):
        (d/(name+'.java')).write_text(content)
    phases = re.search(r'public static final int CREATED[^;]+;', (core/'DualWatch.java').read_text())[0]
    stub('DualWatch','package top.niunaijun.blackbox; public class DualWatch { '+phases+' }')
    stub('Intent','''package android.content;
public class Intent {
  public static final int FLAG_ACTIVITY_NEW_TASK=0x10000000, FLAG_ACTIVITY_MULTIPLE_TASK=0x8000000,
    FLAG_ACTIVITY_NEW_DOCUMENT=0x80000, FLAG_ACTIVITY_RETAIN_IN_RECENTS=0x2000;
  public int flags=8;
  public String key;
  public Intent setIdentifier(String s){key=s; return this;}
  public Intent addFlags(int f){flags|=f; return this;}
}''')
    stub('ActivityInfo','''package android.content.pm; public class ActivityInfo {
  public static final int LAUNCH_SINGLE_TOP=1;
  public String packageName="com.facebook.aura", processName=packageName, name="test.AuraMainActivity",permission;
  public boolean enabled=true,exported=true;
  public int launchMode=1;
}''')
    stub('ResolveInfo','''package android.content.pm; public class ResolveInfo {
  public ActivityInfo activityInfo=new ActivityInfo();
}''')
    stub('LaunchTest','''package top.niunaijun.blackbox.core.system.am;
import android.content.Intent;
import android.content.pm.*;
import java.util.List;
public class LaunchTest {
 public static void main(String[] args) {
   Intent x=DualLaunch.document(new Intent()), y=DualLaunch.document(new Intent());
   assert !x.key.equals(y.key) && x.key.startsWith("ms-dual-") && x.flags==0x18082008 && y.flags==x.flags;
   ResolveInfo ri=new ResolveInfo();
   ActivityInfo a=ri.activityInfo;
   List<ResolveInfo> match=List.of(ri);
   assert DualLaunch.select(match)==a;
   assert DualLaunch.select(null)==null && DualLaunch.select(List.of())==null;
   assert DualLaunch.select(List.of(ri,ri))==null;
   a.exported=false; assert DualLaunch.select(match)==null; a.exported=true;
   a.enabled=false; assert DualLaunch.select(match)==null; a.enabled=true;
   a.launchMode=2; assert DualLaunch.select(match)==null; a.launchMode=1;
   a.permission="restricted"; assert DualLaunch.select(match)==null; a.permission=null;
   a.processName="other"; assert DualLaunch.select(match)==null;
   a.processName=a.packageName="other"; assert DualLaunch.select(match)==null;
   System.out.println("PASS retained proxy flags for both tasks, unique keys, launcher and process constraints");
 }
}''')
    stub('StateTest','''package top.niunaijun.blackboxa.view.main;
import static top.niunaijun.blackbox.DualWatch.*;
public class StateTest {
 static final Object proc=new Object();
 static DualState start(int id, Object token, DualState peer) {
   DualState a=new DualState(7);
   assert a.pending() && !a.restore(7,1,true);
   assert a.accept(CREATED,id,7,proc,token,peer).equals("created");
   assert a.pending();
   assert a.accept(RESUMED,id,7,proc,token,peer).equals("resumed");
   assert !a.restore(7,1,true);
   assert a.accept(STOPPED,id,7,proc,token,peer).equals("stopped");
   return a;
 }
 public static void main(String[] args) {
   Object x=new Object(),y=new Object();
   DualState a=start(21,x,null),b=start(22,y,a);
   for (DualState s:new DualState[]{a,b,a,b}) {
     assert !s.restore(8,1,true) && !s.restore(7,0,true) && !s.restore(7,2,true);
     assert !s.restore(7,1,false) && s.restore(7,1,true);
     assert s.pending() && !s.restore(7,1,true);
     assert s.accept(RESUMED,s.task,7,proc,s.instance,null).equals("restored");
     assert s.accept(STOPPED,s.task,7,proc,s.instance,null).equals("stopped");
   }
   assert new DualState(7).accept(CREATED,21,7,proc,y,a).equals("pair_mismatch");
   assert new DualState(7).accept(CREATED,22,7,proc,x,a).equals("pair_mismatch");
   assert new DualState(7).accept(CREATED,22,7,new Object(),y,a).equals("pair_mismatch");
   assert new DualState(7).accept(CREATED,22,8,proc,y,a).equals("invalid_report");
   assert new DualState(7).accept(RESUMED,22,7,proc,y,a).equals("changed");
   assert a.restore(7,1,true);
   assert a.accept(RESUMED,21,7,proc,y,b).equals("changed");
   assert !a.restore(7,1,true);
   assert b.accept(LOST,22,7,proc,y,a).equals("lost");
   assert b.accept(RESUMED,22,7,proc,y,a).equals("ignored");
   DualState stale=start(99,x,null);
   assert stale.restore(7,1,true);
   stale.invalidate("timeout");
   assert stale.accept(RESUMED,99,7,proc,x,null).equals("ignored");
   assert !stale.restore(7,1,true);
   System.out.println("PASS A-B-A-B, distinct instances, same process, user, death, reuse, late callbacks");
 }
}''')
    subprocess.run(['javac','-d',d,app/'DualState.java',core/'core/system/am/DualLaunch.java',*d.glob('*.java')], check=True)
    for cls in ['blackbox.core.system.am.LaunchTest','blackboxa.view.main.StateTest']:
        subprocess.run(['java','-ea','-cp',d,'top.niunaijun.'+cls], check=True)
