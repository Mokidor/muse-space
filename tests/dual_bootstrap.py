"""Isolate the real service lookup methods with a deterministic provider.
Run with JDK 21. Set PACE_MT38 to the previous checkout for comparison.
No Android startup, Binder scheduling or elapsed time is simulated here.
"""
import os
import subprocess
import re
from pathlib import Path
from tempfile import TemporaryDirectory

root=Path(__file__).resolve().parents[1]
core=Path('Bcore/src/main/java/top/niunaijun/blackbox/BlackBoxCore.java')
versions=[('rc120',root/core)]
if os.environ.get('PACE_MT38'):
 versions.insert(0,('mt38',Path(os.environ['PACE_MT38'])/core))
for label,src in versions:
 s=src.read_text()
 batch=s[s.index('    public boolean areServicesAvailable()'):s.index('    private IBinder createFallbackService(')]
 names=sorted(set(re.findall('ServiceManager.([A-Z_]+)',batch)))
 assert len(names)==8
 init=s[s.index('    public void ensureBlackProcessInitialized()'):s.index('    public void doAttachBaseContext(')]
 prefetch=s[s.index('initialProbe = new java.util'):s.index('} catch (RuntimeException ignored) { initialProbe')].strip() if label in ("mt38","rc120") else ''
 head='''
 import java.util.*;
 import java.util.concurrent.*;
 class Core {
 static boolean debug=true,main=true;
 static class SpaceTrace {static boolean shortcuts(){return debug;} static boolean enabled(){return debug;}}
 static class ServiceManager {'''+' '.join('static final String '+v+'="'+v+'";' for v in names)+'''}
 static class IBinder {boolean alive=true; boolean isBinderAlive(){return alive;}}
 static class Bundle {IBinder binder;void putString(String k,String v){}}
 static class BundleCompat {static IBinder getBinder(Bundle v,String key){return v.binder;}}
 static class ProxyManifest { static String getBindProvider(){return "test";}}
 static class ProviderCall {
  static int calls, fault;
  static Bundle callSafely(Object... args){
   Bundle b=new Bundle();b.binder=new IBinder();
   if(++calls==1)switch(fault){
    case 1:return null;
    case 2:b.binder=null;break;
    case 3:b.binder.alive=false;break;
    case 4:throw new RuntimeException();
   }
   return b;
  }
 }
 static String TAG="t";
 static class Slog {static void d(Object... x){}static void w(Object... x){}static void e(Object... x){}}
 int probes,started,fallback,notified;
 boolean mServicesInitialized;
 Object bootstrapLock=new Object();
 void bootTime(String phase){}
 Map<String,IBinder> mServices=new HashMap<>();
 boolean isMainProcess(){return main;}
 boolean isBlackProcessRunning(){probes++;return true;}
 IBinder createFallbackService(String n){fallback++;return null;}
 void notifyServiceAvailableCallbacks(){notified++;}
 void startBlackProcess(){started++;}
 FutureTask<Boolean> initialProbe;
 void probe(){'''+prefetch+'''}
 '''
 tail='''
 public static void main(String[] args){
  boolean newer=true;
  for(int mode=0;mode<=6;mode++){

   main=mode!=6;debug=mode!=5;
   Core c=new Core();
   ProviderCall.calls=0; ProviderCall.fault=mode;
   if(debug && main)c.probe();
   if(!newer||!debug||!main)c.ensureBlackProcessInitialized();
   assert c.areServicesAvailable() && c.mServices.size()==8 && c.notified==1 && c.started==0 && c.fallback==0;
   assert c.mServices.values().stream().allMatch(s->s.isBinderAlive());
   assert ProviderCall.calls==((mode>0 && mode<5)?9:8);
   assert c.initialProbe==null;
   assert c.probes==(!main?0:!debug?10:mode==0?2:3);
   int old=c.probes;
   assert c.getService(ServiceManager.ACTIVITY_MANAGER)!=null && old==c.probes;
   System.out.println("PASS "+args[0]+" mode="+mode+" probes="+old+" lookups="+ProviderCall.calls);
  }
 }
 }
 '''
 with TemporaryDirectory() as temp:
  dest=Path(temp)
  (dest/'Core.java').write_text(head+batch+init+tail)
  subprocess.run(['javac','Core.java'],cwd=dest,check=True)
  subprocess.run(['java','-ea','Core',label],cwd=dest,check=True)
