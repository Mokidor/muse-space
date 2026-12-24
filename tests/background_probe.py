"""JDK 21. Real receiver/probe methods with synthetic dispatch and a virtual clock."""
from pathlib import Path
import subprocess,tempfile
root=Path(__file__).resolve().parents[1]
b=root/'Bcore/src/main/java/top/niunaijun/blackbox'
folder=b/'core/system/notification'
checks=(folder/'NotificationChecks.java').read_text()
push=checks[checks.index('public static boolean registration('):checks.index('public static void delivery(')]
inner=(b/'fake/delegate/InnerReceiverDelegate.java').read_text()
perform=inner[inner.index('public void performReceive('):]
code='''
import java.util.*;
class Looper {static Looper getMainLooper(){return null;}}
class SystemClock {static long now;static long elapsedRealtime(){return now;}}
class Handler {
 static long base; static Map<Integer,Runnable> pending=new HashMap<>();
 Handler(Looper l){}
 void removeCallbacksAndMessages(Object token){pending.clear();}
 void postDelayed(Runnable r,int delay){base=SystemClock.now;assert pending.put(delay,r)==null;}
 static void tick(int delay,int late){SystemClock.now=base+delay+late;pending.remove(delay).run();}
}
enum Client { '''+checks.split('public enum Client {')[1].split('}')[0]+''' }
class NotificationChecks {
 static List<Client> events=new ArrayList<>();
 static void client(Client event){events.add(event);}
'''+push+'''
}
class Bundle {}
class RemoteException extends Exception {}
class Intent {
 String action,pkg; Intent target; Component component; Map<String,Object> fields=new HashMap<>();
 Intent(String action){this.action=action;}
 void setExtrasClassLoader(Object o){} void setPackage(String s){pkg=s;}
 String getAction(){return action;} String getPackage(){return pkg;} Component getComponent(){return component;}
 void putExtra(String s,Object v){fields.put(s,v);}
 Intent getParcelableExtra(String s){return (Intent)fields.get(s);}
 int getIntExtra(String s,int d){return fields.get(s) instanceof Integer i?i:d;}
 boolean getBooleanExtra(String s,boolean d){return fields.get(s) instanceof Boolean v?v:d;}
}
record Component(String getPackageName){}
class Context {
 int broadcasts;Intent out;
 Object getClassLoader(){return null;}
 void sendBroadcast(Intent i){broadcasts++;out=i;}
}
class PendingResultData {PendingResultData(Object p){}}
class BroadcastReceiver {
 class PendingResult {void finish(){}}
 PendingResult goAsync(){return new PendingResult();}
 public void onReceive(Context c,Intent i){}
}
class BlackBoxCore {
 static int manifests;
 static Context getApplication(){return null;}
 static String getHostPkg(){return "host";}
 static BlackBoxCore getBActivityManager(){return new BlackBoxCore();}
 void scheduleBroadcastReceiver(Intent i,PendingResultData p,int user)throws RemoteException{assert user==7;manifests++;}
}
class BActivityThread {
 static int user=7;static int getUserId(){return user;}
 static String getAppPackageName(){return "client";}
}
class Slog {static void e(String t,String m,Throwable e){throw new AssertionError(e);}}
class BRIIntentReceiver {
 static int deliveries;
 static BRIIntentReceiver get(Object o){return new BRIIntentReceiver();}
 void performReceive(Intent i,int r,String s,Bundle b,boolean ordered,boolean sticky,int user){deliveries++;}
}
class Delegate {
 String TAG="";Object mIntentReceiver=new Object();
 void receive(Intent i)throws Exception{performReceive(i,0,null,null,false,false,0);}
'''+perform.replace('NotificationChecks.Client.','Client.')+'''
class Run {
 public static void main(String[] args)throws Exception {
    Object a=new Object(),b=new Object();
    var events=NotificationChecks.events;
    BackgroundProbe.transition(a,true);BackgroundProbe.transition(b,true);
    BackgroundProbe.transition(b,false);assert Handler.pending.isEmpty();
    BackgroundProbe.transition(a,false);BackgroundProbe.transition(a,false);
    assert Handler.pending.size()==3;
    var stale=Handler.pending.get(15000);
    BackgroundProbe.transition(b,true);assert Handler.pending.isEmpty();
    BackgroundProbe.transition(b,false);stale.run();assert events.isEmpty();
    Handler.tick(15000,5000);Handler.tick(90000,0);Handler.tick(300000,100);
    assert events.equals(List.of(Client.background_15s,Client.background_90s,Client.background_300s));
    BackgroundProbe.transition(b,true);BackgroundProbe.transition(b,false);
    Handler.tick(15000,5001);assert events.get(3)==Client.background_delayed;
    Handler.tick(90000,5001);Handler.tick(300000,9000);
    assert events.get(4)==Client.background_90s_late && events.get(5)==Client.background_300s_late;
    BackgroundProbe.transition(b,true);BackgroundProbe.transition(b,false);
    var late=Handler.pending.get(300000);BackgroundProbe.transition(b,true);late.run();
    assert events.size()==6;
    BackgroundProbe.transition(a,true);assert Handler.pending.isEmpty();
    System.out.println("PASS multiwindow, stale timer, duplicate stop, 15/90/300s, delayed wake and cancel");
    var receiver=new ProxyBroadcastReceiver();var client=new Delegate();
    for(String action:List.of("com.google.android.c2dm.intent.RECEIVE","com.google.firebase.MESSAGING_EVENT",
            "com.google.android.c2dm.intent.REGISTRATION","com.google.android.c2dm.intent.REGISTER",
            "com.google.iid.TOKEN_REQUEST")){
        var ctx=new Context();var target=new Intent(action);target.setPackage("client");
        var shadow=new Intent(action);ProxyBroadcastRecord.saveStub(shadow,target,7);
        BlackBoxCore.manifests=0;BRIIntentReceiver.deliveries=0;
        receiver.onReceive(ctx,shadow);assert ctx.broadcasts==0 && BlackBoxCore.manifests==1;
        client.receive(shadow);assert BRIIntentReceiver.deliveries==1;
        shadow.component=new Component("host");
        receiver.onReceive(ctx,shadow);assert ctx.broadcasts==1 && BlackBoxCore.manifests==2;
        receiver.onReceive(ctx,ctx.out);assert ctx.broadcasts==1 && BlackBoxCore.manifests==2;
        client.receive(ctx.out);assert BRIIntentReceiver.deliveries==2;
        System.out.println("PASS one dispatch per proxy receive, no recursive push, explicit dynamic copy");
        BActivityThread.user=8;client.receive(shadow);BActivityThread.user=7;
        target.component=new Component("other");client.receive(shadow);
        target.component=new Component("client");target.setPackage("other");client.receive(shadow);
        target.setPackage("client");shadow.fields.remove("_B_|_user_id_");BActivityThread.user=0;
        client.receive(shadow);receiver.onReceive(ctx,shadow);BActivityThread.user=7;
        assert BRIIntentReceiver.deliveries==2 && BlackBoxCore.manifests==2;
        assert events.get(events.size()-1)==(NotificationChecks.registrationBroadcast(action)?
                Client.registration_profile_blocked:Client.push_profile_blocked);
        System.out.println("PASS wrong profile, component, package and missing user fail closed");
    }
    assert NotificationChecks.registration("com.google.android.c2dm.intent.REGISTER","com.google.android.gms");
    assert !NotificationChecks.registration("com.google.android.c2dm.intent.REGISTER","foreign");
    assert !NotificationChecks.registration("unrelated","com.google.android.gms");
    events.clear();NotificationChecks.registrationResult(1);NotificationChecks.registrationResult(0);
    client.receive(new Intent("com.google.android.c2dm.intent.REGISTRATION"));
    assert events.equals(List.of(Client.registration_bind_ok,Client.registration_bind_refused,Client.registration_response));
    System.out.println("PASS registration classification, bind result and response marker");
    var ctx=new Context();Intent normal=new Intent("normal");
    ProxyBroadcastRecord.saveStub(normal,new Intent("normal"),7);
    receiver.onReceive(ctx,normal);assert ctx.broadcasts==1;
    System.out.println("PASS ordinary broadcast relay unchanged");
 }
}
'''
for path in (folder/'BackgroundProbe.java',b/'proxy/record/ProxyBroadcastRecord.java',b/'proxy/ProxyBroadcastReceiver.java'):
    text=path.read_text()
    code+='\n'+text[text.index('public '):].replace('public final class','final class').replace('public class','class')
with tempfile.TemporaryDirectory() as d:
    Path(d,'Run.java').write_text(code)
    subprocess.run(['javac','Run.java'],cwd=d,check=True)
    subprocess.run(['java','-ea','Run'],cwd=d,check=True,timeout=20)
