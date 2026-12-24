"""Exercise the cold deadline policy and synthetic Android tombstone messages."""
import subprocess
import tempfile
from pathlib import Path
b=Path(__file__).resolve().parents[1]/'Bcore/src/main/java/top/niunaijun/blackbox'
source=(b/'TabProbe.java').read_text()
start=source.index('static final class ColdRun')
assert source[start:].count('node.performAction(')==1
assert source.index('firstDocument.take(multi,newRoot,selected == -1)',start)>source.index('b.getBinder("challenge") != challenge',start)
assert source.index('status(3);',start)<source.index('node.performAction(',start)<source.index('status(4);',start)
core=b/'core/system'
gate="""package top.niunaijun.blackbox;
public class GateCheck {
 public static void main(String[] args){
    var cold=new ColdStartGate();
    assert !cold.take(false,true,true) && !cold.take(true,false,true) && !cold.take(true,true,false);
    assert cold.take(true,true,true) && !cold.take(true,true,true);
    assert new ColdStartGate().take(true,true,true);
    System.out.println("PASS first eligible document per process only, warm and preselected unchanged");
    assert ColdStartGate.waitMillis(100,100,1600,5000,false)==224;
    assert ColdStartGate.waitMillis(324,100,1600,5000,true)==32;
    assert ColdStartGate.waitMillis(356,100,1600,5000,false)==0;
    assert ColdStartGate.waitMillis(740,100,1600,5000,true)<0;
    assert ColdStartGate.waitMillis(100,100,324,5000,true)<0;
    assert ColdStartGate.waitMillis(100,100,1600,324,false)<0;
    assert ColdStartGate.waitMillis(1610,100,1600,5000,false)<0;
    assert ColdStartGate.waitMillis(99,100,1600,5000,false)<0;
    System.out.println("PASS layout settles, never extends deadlines, no action replay");
 }
}"""
frames="""package top.niunaijun.blackbox.core.system;
import java.io.*;
import java.util.*;
public class Frames {
 static byte[] blob(int key,byte[] data){
    var out=new ByteArrayOutputStream();
    if(key>=128){out.write(key);out.write(1);}else out.write(key);
    if(data.length>=128)throw new AssertionError();
    out.write(data.length);out.writeBytes(data);return out.toByteArray();
 }
 static byte[] cat(byte[]... parts){var b=new ByteArrayOutputStream();for(var p:parts)b.writeBytes(p);return b.toByteArray();}
 static byte[] trace(int id,String path){
    return blob(130,cat(new byte[]{8,(byte)id},blob(18,blob(34,blob(50,path.getBytes())))));
 }
 static String read(byte[] bytes){return NativeSummary.read(new ByteArrayInputStream(bytes),5,7).name();}
 public static void main(String[] args){
    byte[] header={40,5,48,6,56,7};
    byte[] base=cat(header,blob(114,"SECRET".getBytes()),trace(4,"/system/libart.so"));
    byte[] ok=cat(base,trace(6,"/data/app/SECRET/libblackbox.so"));
    assert read(ok).equals("native_container");
    var where=new top.niunaijun.blackbox.core.system.notification.NotificationChecks.Event[1];
    NativeSummary.read(new ByteArrayInputStream(ok),5,7,where);
    assert where[0].name().equals("native_worker_thread");
    NativeSummary.read(new ByteArrayInputStream(cat(new byte[]{40,5,48,5,56,7},trace(5,"/system/libart.so"))),5,7,where);
    assert where[0].name().equals("native_main_thread");
    NativeSummary.read(new ByteArrayInputStream(ok),5,6,where);
    assert where[0]==null;
    assert read(cat(base,trace(6,"/system/libhwui.so"))).equals("native_graphics");
    assert read(cat(base,trace(6,"/data/app/SECRET/m.so"))).equals("native_app");
    assert read(base).equals("native_unavailable");
    assert NativeSummary.read(new ByteArrayInputStream(ok),6,7).name().equals("native_unavailable");
    assert NativeSummary.read(new ByteArrayInputStream(ok),5,6).name().equals("native_unavailable");
    for(int i=0;i<ok.length;i++)assert read(Arrays.copyOf(ok,i)).equals("native_unavailable");
    assert read(new byte[]{(byte)255,(byte)255,(byte)255,(byte)255,(byte)255}).equals("native_unavailable");
    assert read(new byte[800000]).equals("native_unavailable");
    System.out.println("PASS native frame families, PID and UID checks, unrelated threads, truncation and size bound");
 }
}"""
with tempfile.TemporaryDirectory() as t:
 d=Path(t)
 (d/'GateCheck.java').write_text(gate)
 (d/'Frames.java').write_text(frames)
 enum=(core/'notification/NotificationChecks.java').read_text().split('public enum Event {')[1].split('}')[0]
 (d/'NotificationChecks.java').write_text('package top.niunaijun.blackbox.core.system.notification; public class NotificationChecks{public enum Event{'+enum+'}}')
 subprocess.run(['javac','-d',d,b/'ColdStartGate.java',core/'NativeSummary.java',*d.glob('*.java')],check=True)
 for cls in ('GateCheck','core.system.Frames'):
    subprocess.run(['java','-ea','-cp',d,'top.niunaijun.blackbox.'+cls],check=True)
