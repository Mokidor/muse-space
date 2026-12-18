"""Probe observability on a JVM. Synthetic outcomes, no Muse implementation or data."""

def callback_fixture(src, pkg):
    service = (src.parent / 'service/IActivityManagerProxy.java').read_text()
    begin = service.index("public Object invoke(Object proxy, Method method, Object[] args)")
    invoke = service[begin:service.index("\n    }", begin) + 6]
    return r'''import java.lang.reflect.Method;
import android.app.PendingIntent;
import android.app.ActivityManager.PendingIntentInfo;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;
public class CallbackCheck {
    static class Slog {
        static void w(String t,String m,Throwable e){}
        static void e(String t,String m,Throwable e){}
    }
    static final String TAG="test";
    static class Parent {
        int mode, count;
        final PendingIntentInfo reply = new PendingIntentInfo("SECRET.host");
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            count++;
            if(mode==1) throw new SecurityException();
            if(mode==2 && count==1) throw new IllegalStateException();
            return mode==3 ? null : reply;
        }
    }
    static class Proxy extends Parent { INVOKE }
    static void getInfoForIntentSender(){}
    // A fake framework call goes through the production observer and AMS wrapper.
    static Object query(Proxy p, PendingIntent pi) {
        try {
            Object[] args={(android.os.IInterface)()->pi.token};
            return p.invoke(null,CallbackCheck.class.getDeclaredMethod("getInfoForIntentSender"),args);
        } catch(Throwable ex){throw new AssertionError(ex);}
    }
    enum Scenario { REJECT, EARLY_CLEAR, HANDOFF_COPY, QUERY_INSIDE }
    static String run(int mode, Scenario scenario) throws Exception {
        Log.text="";
        var p=new Proxy(); p.mode=mode;
        var a=new AuraMainActivity();
        var i=new Intent(); a.current=new Intent(); a.current.data=null; a.current.action="MAIN";
        var pi=new PendingIntent(); i.b.value=pi;
        pi.system=()->query(p,pi);
        String original=i.data;
        Intent queued=null;
        long start=SystemClock.now;
        try(var scope=SpaceSenderScope.begin(a,"newintent",i)){
            assert scope!=null && original!=null;
            if(scenario==Scenario.EARLY_CLEAR){queued=new Intent(i);i.data=null;}
            String creator=pi.getCreatorPackage();
            assert p.count==(mode==2?2:1);
            assert (creator==null)==(mode==1||mode==3);
            if(mode==0){
                assert creator.equals("SECRET.host");
                if(scenario==Scenario.HANDOFF_COPY)queued=new Intent(i);
                if(scenario==Scenario.QUERY_INSIDE){
                    var c=IdentityTrace.begin(IdentityTrace.Op.pkg,true);
                    SpaceLookupWindow.packageLookup(creator,false,false);
                    c.done(true,null);
                }
            }
            i.data=null;
        }
        assert i.data==null && i.b.value==pi && a.current.data==null;
        if(scenario==Scenario.HANDOFF_COPY || scenario==Scenario.EARLY_CLEAR)
            assert queued!=null && original.equals(queued.data);
        else assert queued==null;
        if(mode!=0){
            SpaceLookupWindow.end(a);
            assert Log.text.contains("anchor getter=package lane=delivery");
            return Log.text;
        }
        // Same aggregate counts as the local report. Order and values are synthetic.
        SystemClock.now=start+3;
        Thread worker=new Thread(()->{
            for(int j=0;j<14;j++){
                var op=j<7?IdentityTrace.Op.pkg:j==7?IdentityTrace.Op.app:IdentityTrace.Op.reverse;
                var c=IdentityTrace.begin(op,true);
                Object value=null;
                if(j>=4 && j<7){
                    var info=new android.content.pm.PackageInfo();
                    if(j==4)info.signatures=new Object[1];
                    if(j==6)IdentityTrace.mark(op,IdentityTrace.Source.local,IdentityTrace.Fault.none);
                    value=info;
                }
                if(j==7)value=new Object();
                if(j>7)value=new String[]{"SECRET"};
                c.done(true,value);
            }
        });
        worker.start();worker.join();
        SystemClock.now=start+3000;
        assert IdentityTrace.begin(IdentityTrace.Op.pkg,true)==null;
        String log=Log.text.replaceAll("win=[0-9]+","win=X");
        assert log.contains("reply creator=container") && !log.contains("SECRET");
        assert log.lines().filter(x->x.contains("lane=other at=post seen=true target=unknown")).count()==14;
        if(scenario!=Scenario.QUERY_INSIDE){
            assert log.lines().count()==19 && !log.contains("at=callback");
            assert log.contains("end reason=timeout started=14 finished=14 overflow=false anchor=true");
        }
        return log;
    }
    public static void main(String[] args)throws Exception{
        assert !run(1,Scenario.REJECT).contains("reply creator=");
        assert !run(2,Scenario.REJECT).contains("reply creator=");
        assert run(3,Scenario.REJECT).contains("reply creator=noReply");
        String baseline=run(0,Scenario.REJECT);
        assert baseline.equals(run(0,Scenario.EARLY_CLEAR));
        assert baseline.equals(run(0,Scenario.HANDOFF_COPY));
        assert run(0,Scenario.QUERY_INSIDE).contains("lane=delivery at=callback seen=true target=host");
        System.out.println("PASS AMS: normal, exception default, retry, null; 19 synthetic events indistinguishable for rejection, clear first and handoff copy; in-callback query detected");
    }
}'''.replace('INVOKE',invoke)
