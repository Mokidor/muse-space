"""Exercise the release gate with no Android system or desktop data."""
import subprocess, tempfile
from pathlib import Path
root = Path(__file__).resolve().parents[1]
source = root/'Bcore/src/main/java/top/niunaijun/blackbox/SpaceTrace.java'
with tempfile.TemporaryDirectory() as temp:
    t=Path(temp)
    for name,body in {
        'android.content.Context':'''class Context {
          public String name;
          public String getPackageName(){return name;}
          public android.content.pm.ApplicationInfo info=new android.content.pm.ApplicationInfo();
          public android.content.pm.ApplicationInfo getApplicationInfo(){return info;}
        }''',
        'android.app.Activity':'class Activity {}',
        'android.content.Intent':'class Intent {}',
        'android.content.pm.ApplicationInfo':'class ApplicationInfo {public static final int FLAG_DEBUGGABLE=2;public int flags;}'
    }.items():
        pkg,cls=name.rsplit('.',1)
        (t/(cls+'.java')).write_text('package '+pkg+'; public '+body)
    (t/'Test.java').write_text('''import top.niunaijun.blackbox.SpaceTrace;
    public class Test {
      public static void main(String[] args){
        var c=new android.content.Context();
        assert !SpaceTrace.shortcuts() && !SpaceTrace.enabled();
        for (String app:new String[]{"com.local.musespace.dev","com.local.musespace.spacetrace","com.facebook.aura","com.local.musespace"}){
          c.name=app;
          for(int flags:new int[]{2,0}){
            c.info.flags=flags;
            SpaceTrace.init(c);
            assert SpaceTrace.shortcuts()==(flags==0 && app.equals("com.local.musespace"));
            assert !SpaceTrace.skipPresence() && !SpaceTrace.enabled();
            SpaceTrace.event("com.facebook.aura",1,"test",null);
          }
        }
        SpaceTrace.dualBind();
        assert SpaceTrace.skipPresence() && !SpaceTrace.enabled();
      }
    }''')
    subprocess.run(['javac','-d',t,source,*t.glob('*.java')],check=True)
    subprocess.run(['java','-ea','-cp',t,'Test'],check=True,cwd=t)
    assert not list(t.glob('*.txt'))
    print("PASS release gate, diagnostic rejection, normal and dual bind, no trace file")
