"""JDK 21. Run the actual helper and reflection code with no device or real link."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess

root=Path(__file__).resolve().parents[1]
b=root/'Bcore/src/main/java/top/niunaijun/blackbox'
delegate=(b/'fake/delegate/BaseInstrumentationDelegate.java').read_text()
assert delegate.count('ShareLaunch.invoke(invokeExecStartActivity(')==6
proxy=(b/'fake/service/ActivityManagerCommonProxy.java').read_text()
assert proxy.index('replaceFirstAppPkg(args)') < proxy.index('ShareLaunch.systemChooser(intent)') < proxy.index('resolveActivity(')
stubs={
'android.os.SystemClock':'class SystemClock {public static long now;public static long elapsedRealtime(){return now;}}',
'android.content.Context':'class Context {public java.io.File getNoBackupFilesDir(){return new java.io.File(".");}}',
'android.app.Activity':'class Activity {public static int RESULT_CANCELED=0;}',
'android.app.Instrumentation':'''class Instrumentation { public static record ActivityResult(int code,Object data){} }''',
'android.content.ActivityNotFoundException':'class ActivityNotFoundException extends RuntimeException {}',
'android.os.BadParcelableException':'class BadParcelableException extends RuntimeException {}',
'android.os.RemoteException':'class RemoteException extends Exception {}',
'android.widget.Toast':'''class Toast {
 public static int LENGTH_SHORT=0, count;
 public static Toast makeText(android.content.Context c,String s,int d){assert !s.contains("SECRET");return new Toast();}
 public void show(){count++;}
}''',
'top.niunaijun.blackbox.BlackBoxCore':'''class BlackBoxCore {public static android.content.Context getContext(){return new android.content.Context();}}''',
'top.niunaijun.blackbox.app.BActivityThread':'''class BActivityThread {
 public static String pkg="com.facebook.aura"; public static String getAppPackageName(){return pkg;}
}''',
'android.content.Intent':'''class Intent {
 public static final String ACTION_CHOOSER="chooser",ACTION_SEND="send",EXTRA_TEXT="text",EXTRA_INTENT="intent",EXTRA_STREAM="stream";
 public String action,type,pkg,component,data; public Intent selector; public boolean malformed;
 public java.util.Map<String,Object> extras=new java.util.HashMap<>();
 public Intent(String a){action=a;} public String getAction(){return action;} public String getType(){return type;}
 public String getComponent(){return component;} public String getPackage(){return pkg;}
 public Intent getSelector(){return selector;} public String getData(){return data;}
 public Object getParcelableExtra(String key){if(malformed)throw new android.os.BadParcelableException();return extras.get(key);}
 public boolean hasExtra(String key){return extras.containsKey(key);}
}'''
}
test="""
import android.app.*;
import android.content.*;
import android.os.*;
import top.niunaijun.blackbox.*;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Reflector;
import java.lang.reflect.*;
import java.nio.file.*;

public class ShareTest extends Instrumentation {
  static int calls;
  static Intent expected;
  static Object token=new Object(), options=new Object();
  static Activity sender=new Activity();
  static int code;
  static boolean dispatch;
  public static int forward(){if(code==-99)throw new SecurityException("SECRET");return code;}
  static Throwable error;
  static ActivityResult success=new ActivityResult(5,token);
  public ActivityResult launch(Object c,Object b,Object t,Object a,Intent i,int code,Object opt) throws Throwable {
    ++calls;
    assert i==expected && token==t && code==87 && options==opt;
    if(dispatch){
      var api=ShareTest.class.getMethod("forward");
      if(ShareTest.code==99)ShareLaunch.virtualRoute(i);
      else assert (int)ShareLaunch.dispatch(i,api,null,new Object[]{})==ShareTest.code;
      return null;
    }
    if(error!=null)throw error;
    return success;
  }
  static ActivityResult run(Intent i,Throwable failure) throws Exception {
    expected=i;error=failure;
    var m=Reflector.on(ShareTest.class).method("launch",Object.class,Object.class,Object.class,
        Object.class,Intent.class,int.class,Object.class);
    int prior=calls;
    try{return ShareLaunch.invoke(m,new ShareTest(),new Object[]{sender,null,token,null,i,87,options});}
    finally{assert calls==prior+1;}
  }
  static void unchanged(Intent i) throws Exception {
    var expected=new SecurityException("SECRET");
    try{run(i,expected);throw new AssertionError("intercepted unrelated failure");}
    catch(Exception e){assert e.getCause()==expected;}
  }
  static void pass(String s){System.out.println("PASS "+s);}
  public static void main(String[] args)throws Exception {
    var ctx=new Context();
    var s=new Intent("send");s.type="text/plain";
    String payload="https://example.invalid/Invite/Aa?token=SECRET%2Fx&v=Y";
    s.extras.put("text",payload);
    var c=new Intent("chooser");c.extras.put("intent",s);c.extras.put("result",token);
    assert ShareLaunch.systemChooser(c) && !ShareLaunch.systemChooser(s);
    assert run(c,null)==success && run(s,null)==success;
    assert c.extras.get("intent")==s && c.extras.get("result")==token && s.extras.get("text")==payload;
    pass("same chooser, mixed-case URL, query, token, request code, options and result");
    var denied=new SecurityException("SECRET");
    var chain=new UndeclaredThrowableException(new InvocationTargetException(denied));
    for(var failure:new Throwable[]{chain,new ActivityNotFoundException(),new BadParcelableException(),
                                  new IllegalArgumentException(),new RemoteException()}) {
        var result=run(c,failure);
        assert result.code()==Activity.RESULT_CANCELED && result.data()==null;
    }
    assert android.widget.Toast.count==5;
    pass("permission, missing activity, bad parcel, bad argument and remote errors cancel once without replay");
    var fatal=new IllegalStateException("SECRET",denied);
    try{run(c,fatal);throw new AssertionError();}catch(Exception e){assert e.getCause()==fatal;}
    pass("unexpected application failures still propagate");
    unchanged(new Intent("VIEW"));unchanged(new Intent("MAIN"));unchanged(null);
    BActivityThread.pkg="other";unchanged(c);assert !ShareLaunch.systemChooser(c);BActivityThread.pkg="com.facebook.aura";
    pass("ordinary icons, deep links and other guests unchanged");
    s.pkg="p";unchanged(c);s.pkg=null;s.component="a";unchanged(c);s.component=null;
    s.selector=c;unchanged(c);s.selector=null;s.data="file";unchanged(c);s.data=null;
    s.type="image/png";unchanged(c);s.type="text/plain";s.extras.put("stream",token);unchanged(c);s.extras.remove("stream");
    c.malformed=true;unchanged(c);c.malformed=false;
    c.extras.put("_B_|_target_",token);unchanged(c);
    pass("explicit destination, selector, file, stream, malformed and container requests retain original path");
    String d=ShareLaunch.diagnostics(ctx);
    for(String event:new String[]{"chooser_request","send_request","launch_returned","access_denied","no_handler",
      "invalid_parcel","invalid_argument","service_error","launch_error","other_share"})assert d.contains(event):d;
    Files.writeString(Path.of("share-arbitrary"),"SECRET");
    assert !d.contains("SECRET") && !d.contains("example") && !ShareLaunch.diagnostics(ctx).contains("arbitrary");
    c.extras.remove("_B_|_target_");assert ShareLaunch.systemChooser(c);
    dispatch=true;ShareLaunch.setProcessNumber(4);
    for(int n:new int[]{-1,2,3,99,-99,0}){code=n;run(c,null);}
    ShareLaunch.lifecycle(new Activity(),false);
    assert !ShareLaunch.diagnostics(ctx).contains("sender_paused");
    ShareLaunch.lifecycle(sender,false);ShareLaunch.lifecycle(sender,true);
    String trace=ShareLaunch.diagnostics(ctx);
    for(String event:new String[]{"P4 A","system_call","system_reused","system_accepted","system_threw",
        "system_rejected","virtual_route","sender_paused","sender_resumed"}) assert trace.contains(event):trace;
    assert !trace.contains("SECRET") && trace.lines().count()<=48;
    System.out.println("PASS nested dispatch, start results, sender identity, bounded redacted history");
    try(var f=new java.io.RandomAccessFile("share-checks-v1","rw")){
      for(long off=1;off+8<=f.length();off+=64){f.seek(off);f.writeLong(System.currentTimeMillis()-90000000L);}
    }
    assert ShareLaunch.diagnostics(ctx).isEmpty();
    run(c,null);
    android.os.SystemClock.now=11001;
    ShareLaunch.lifecycle(sender,false);
    assert !ShareLaunch.diagnostics(ctx).contains("sender_paused");
    assert !ShareLaunch.diagnostics(ctx).contains("no_handler");
    pass("fixed labels only, no link or exception text, expired markers excluded");
  }
}
"""
with TemporaryDirectory() as tmp:
    t=Path(tmp)
    for name,body in stubs.items():
        package,cls=name.rsplit('.',1)
        (t/(cls+'.java')).write_text('package '+package+'; public '+body)
    (t/'ShareTest.java').write_text(test)
    subprocess.run(['javac','-sourcepath','','-d',t,b/'ShareLaunch.java',b/'utils/Reflector.java',*t.glob('*.java')],cwd=t,check=True)
    subprocess.run(['java','-ea','-cp',t,'ShareTest'],cwd=t,check=True,timeout=20)
