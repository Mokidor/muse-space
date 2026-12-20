#!/usr/bin/env python3
"""Compile the shipping notification service against deterministic Android contract doubles.

No SDK, dependencies or device needed. This is not an APK/emulator test.
Run: python3 tests/notification_migration.py
Use --service-source to demonstrate the same regression against an older source file.
"""
import argparse
import pathlib
import shutil
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
SERVICE = 'top/niunaijun/blackbox/core/system/notification/'
SOURCES = {
'android/annotation/TargetApi.java': 'package android.annotation; public @interface TargetApi { int value(); }',
'android/annotation/SuppressLint.java': 'package android.annotation; public @interface SuppressLint { String[] value(); }',
'android/os/Build.java': '''package android.os;
public final class Build {
 public static class VERSION { public static int SDK_INT = 28; }
 public static class VERSION_CODES { public static final int M=23,N=24,O=26,P=28,Q=29; }
}''',
'android/os/RemoteException.java': 'package android.os; public class RemoteException extends Exception {}',
'android/os/Binder.java': 'package android.os; public class Binder { public static int getCallingPid() { return 1; } }',
'android/os/Parcel.java': '''package android.os;
public class Parcel {
 public Object value;
 public static Parcel obtain() { return new Parcel(); }
 public void setDataPosition(int n) {} public void recycle() {}
}''',
'android/text/TextUtils.java': '''package android.text;
public class TextUtils {
 public static boolean isEmpty(CharSequence s) { return s == null || s.length() == 0; }
 public static boolean equals(CharSequence a, CharSequence b) { return java.util.Objects.equals(a,b); }
}''',
'android/util/Log.java': '''package android.util;
public class Log {
 public static int w(String a,String b) { return 0; }
 public static int i(String a,String b) { return 0; }
 public static int e(String a,String b,Throwable c) { return 0; }
}''',
'android/content/Context.java': '''package android.content;
public class Context {
 public static final String NOTIFICATION_SERVICE="notification";
 public Object manager;
 public Object getSystemService(String s) { return manager; }
}''',
'android/app/Notification.java': '''package android.app;
public class Notification { public String mChannelId, mGroupKey;
 public Notification(String id) { mChannelId=id; }
}''',
'android/app/NotificationChannel.java': '''package android.app;
import android.os.Parcel;
public class NotificationChannel {
 public String mId, mGroup, description; public CharSequence name;
 public int importance, lightColor, visibility; public Object sound, audio;
 public long[] vibration; public boolean vibrate, lights, bypass, badge, bubbles;
 public static boolean failParcel;
 public NotificationChannel(String id, CharSequence n, int i) { mId=id;name=n;importance=i; }
 public NotificationChannel copy() {
  NotificationChannel c=new NotificationChannel(mId,name,importance);
  c.mGroup=mGroup;c.description=description;c.lightColor=lightColor;c.visibility=visibility;
  c.sound=sound;c.audio=audio;c.vibration=vibration;c.vibrate=vibrate;c.lights=lights;
  c.bypass=bypass;c.badge=badge;c.bubbles=bubbles; return c;
 }
 public String getId(){return mId;} public CharSequence getName(){return name;}
 public String getGroup(){return mGroup;} public void setGroup(String v){mGroup=v;}
 public int getImportance(){return importance;} public void setImportance(int v){importance=v;}
 public String getDescription(){return description;} public void setDescription(String v){description=v;}
 public Object getSound(){return sound;} public Object getAudioAttributes(){return audio;}
 public void setSound(Object s,Object a){sound=s;audio=a;}
 public long[] getVibrationPattern(){return vibration;}
 public void setVibrationPattern(long[] v){vibration=v;vibrate=v!=null&&v.length>0;}
 public boolean shouldVibrate(){return vibrate;} public void enableVibration(boolean v){vibrate=v;}
 public int getLightColor(){return lightColor;} public void setLightColor(int v){lightColor=v;}
 public boolean shouldShowLights(){return lights;} public void enableLights(boolean v){lights=v;}
 public int getLockscreenVisibility(){return visibility;} public void setLockscreenVisibility(int v){visibility=v;}
 public boolean canBypassDnd(){return bypass;} public void setBypassDnd(boolean v){bypass=v;}
 public boolean canShowBadge(){return badge;} public void setShowBadge(boolean v){badge=v;}
 public boolean canBubble(){return bubbles;} public void setAllowBubbles(boolean v){bubbles=v;}
 public void writeToParcel(Parcel p,int flags) {
  if(failParcel) throw new IllegalStateException("injected Parcel failure"); p.value=copy();
 }
 public static final Creator CREATOR=new Creator();
 public static class Creator { public NotificationChannel createFromParcel(Parcel p){return (NotificationChannel)p.value;} }
}''',
'android/app/NotificationChannelGroup.java': '''package android.app;
import java.util.*;
public class NotificationChannelGroup {
 public String mId; public CharSequence name; public boolean blocked;
 public List<NotificationChannel> channels=new ArrayList<>();
 public NotificationChannelGroup(String id,CharSequence n){mId=id;name=n;}
 public String getId(){return mId;} public CharSequence getName(){return name;}
 public boolean isBlocked(){return blocked;}
}''',
'android/service/notification/StatusBarNotification.java': '''package android.service.notification;
public class StatusBarNotification {
 public String getTag(){return null;} public int getId(){return 0;}
}''',
'android/app/NotificationManager.java': '''package android.app;
import java.util.*;
import android.service.notification.StatusBarNotification;
/** Only the documented/AOSP contracts used by these regression cases. Not Android. */
public class NotificationManager {
 public static final int IMPORTANCE_NONE=0,IMPORTANCE_LOW=2,IMPORTANCE_HIGH=4;
 public final Map<String,NotificationChannel> channels=new LinkedHashMap<>();
 public final Map<String,NotificationChannelGroup> groups=new LinkedHashMap<>();
 public final List<NotificationChannel> attempts=new ArrayList<>();
 public int rejectCreates, groupCreates, notified, visible; public boolean dropCreates, failGroupLookup;
 public String lastChannel;
 public NotificationChannel getNotificationChannel(String id) {
  NotificationChannel c=channels.get(id);return c==null?null:c.copy();
 }
 public List<NotificationChannel> getNotificationChannels(){
  List<NotificationChannel> r=new ArrayList<>();for(NotificationChannel c:channels.values())r.add(c.copy());return r;
 }
 public NotificationChannelGroup getNotificationChannelGroup(String id){
  if(failGroupLookup)throw new IllegalStateException("injected group lookup failure");return groups.get(id);
 }
 public List<NotificationChannelGroup> getNotificationChannelGroups(){return new ArrayList<>(groups.values());}
 public void createNotificationChannelGroup(NotificationChannelGroup g){
  groupCreates++;groups.putIfAbsent(g.getId(),g);
 }
 public void createNotificationChannel(NotificationChannel c){
  attempts.add(c.copy());
  if(rejectCreates>0){rejectCreates--;throw new IllegalArgumentException("injected create failure");}
  if(c.getGroup()!=null&&!groups.containsKey(c.getGroup()))throw new IllegalArgumentException("missing group");
  if(dropCreates)return;
  NotificationChannel old=channels.get(c.getId());
  if(old==null){channels.put(c.getId(),c.copy());return;}
  // PreferencesHelper: apps can lower (not raise) an existing channel's importance.
  old.importance=Math.min(old.importance,c.importance);
  // Android cannot move a channel out of an existing group through app registration.
  if(old.mGroup==null)old.mGroup=c.mGroup;
 }
 public void deleteNotificationChannel(String id){channels.remove(id);}
 public void deleteNotificationChannelGroup(String id){
  groups.remove(id);channels.values().removeIf(c->id.equals(c.getGroup()));
 }
 public boolean areNotificationsEnabled(){return true;}
 public StatusBarNotification[] getActiveNotifications(){return new StatusBarNotification[0];}
 public void notify(String tag,int id,Notification n){
  notified++;lastChannel=n.mChannelId;if(isVisible(lastChannel))visible++;
 }
 public boolean isVisible(String id){
  NotificationChannel c=channels.get(id);
  if(c==null||c.importance==0)return false;
  NotificationChannelGroup g=groups.get(c.mGroup);return g==null||!g.blocked;
 }
 public boolean foreground(String id){
  NotificationChannel c=channels.get(id);
  if(c==null)throw new AssertionError("FGS would use a nonexistent channel");
  // Android 9/12 first-FGS behavior: app-created NONE/MIN can be promoted to LOW.
  if(c.importance<=1)c.importance=IMPORTANCE_LOW;
  return isVisible(id);
 }
 public void cancel(String t,int id){} public void cancel(int id){}
}''',
'black/android/app/NotificationChannelContext.java': '''package black.android.app;
public class NotificationChannelContext {
 final android.app.NotificationChannel c;
 public NotificationChannelContext(android.app.NotificationChannel c){this.c=c;}
 public String mId(){return c.mId;} public void _set_mId(String id){c.mId=id;}
}''',
'black/android/app/BRNotificationChannel.java': '''package black.android.app;
public class BRNotificationChannel {
 public static NotificationChannelContext get(android.app.NotificationChannel c){return new NotificationChannelContext(c);}
}''',
'black/android/app/NotificationChannelGroupContext.java': '''package black.android.app;
public class NotificationChannelGroupContext {
 final android.app.NotificationChannelGroup c;
 public NotificationChannelGroupContext(android.app.NotificationChannelGroup c){this.c=c;}
 public String mId(){return c.mId;} public void _set_mId(String id){c.mId=id;}
 public java.util.List<android.app.NotificationChannel> mChannels(){return c.channels;}
}''',
'black/android/app/BRNotificationChannelGroup.java': '''package black.android.app;
public class BRNotificationChannelGroup {
 public static NotificationChannelGroupContext get(android.app.NotificationChannelGroup c){return new NotificationChannelGroupContext(c);}
}''',
'black/android/app/NotificationOContext.java': '''package black.android.app;
public class NotificationOContext {
 final android.app.Notification n;
 public NotificationOContext(android.app.Notification n){this.n=n;}
 public Object _check_mChannelId(){return this;} public Object _check_mGroupKey(){return this;}
 public String mChannelId(){return n.mChannelId;} public void _set_mChannelId(String id){n.mChannelId=id;}
 public String mGroupKey(){return n.mGroupKey;} public void _set_mGroupKey(String id){n.mGroupKey=id;}
}''',
'black/android/app/BRNotificationO.java': '''package black.android.app;
public class BRNotificationO { public static NotificationOContext get(android.app.Notification n){return new NotificationOContext(n);} }
''',
 'top/niunaijun/blackbox/BlackBoxCore.java': '''package top.niunaijun.blackbox;
public class BlackBoxCore {
 public static final android.content.Context CONTEXT=new android.content.Context();
 public static android.content.Context getContext(){return CONTEXT;}
}''',
 'top/niunaijun/blackbox/core/system/ISystemService.java': 'package top.niunaijun.blackbox.core.system; public interface ISystemService { void systemReady(); }',
 'top/niunaijun/blackbox/core/system/ProcessRecord.java': 'package top.niunaijun.blackbox.core.system; public class ProcessRecord { public String getPackageName(){return "test.pkg";} }',
 'top/niunaijun/blackbox/core/system/BProcessManagerService.java': '''package top.niunaijun.blackbox.core.system;
public class BProcessManagerService {
 public static BProcessManagerService get(){return new BProcessManagerService();}
 public ProcessRecord findProcessByPid(int pid){return null;}
 public void backfillProcessPid(int pid,String pkg,int user){}
}''',
 'top/niunaijun/blackbox/utils/NotificationIconHelper.java': '''package top.niunaijun.blackbox.utils;
public class NotificationIconHelper { public static void sanitizeInServer(android.app.Notification n,String pkg){} }
''',
 'top/niunaijun/blackbox/utils/compat/BuildCompat.java': '''package top.niunaijun.blackbox.utils.compat;
public class BuildCompat { public static boolean isOreo(){return android.os.Build.VERSION.SDK_INT>=26;} }
''',
 SERVICE+'NotificationChannelManager.java': '''package top.niunaijun.blackbox.core.system.notification;
public class NotificationChannelManager { public static NotificationChannelManager get(){return new NotificationChannelManager();} }
''',
 SERVICE+'IBNotificationManagerService.java': '''package top.niunaijun.blackbox.core.system.notification;
import android.app.*;import android.os.RemoteException;import java.util.List;
public interface IBNotificationManagerService {
 NotificationChannel getNotificationChannel(String p,String c,int u)throws RemoteException;
 List<NotificationChannel> getNotificationChannels(String p,int u)throws RemoteException;
 List<NotificationChannelGroup> getNotificationChannelGroups(String p,int u)throws RemoteException;
 void createNotificationChannel(String p,NotificationChannel c,int u);
 void deleteNotificationChannel(String p,String c,int u);
 void createNotificationChannelGroup(String p,NotificationChannelGroup c,int u);
 void deleteNotificationChannelGroup(String p,String c,int u);
 void enqueueNotificationWithTag(String p,int id,String tag,Notification n,int u);
 void cancelNotificationWithTag(String p,int id,String tag,int u)throws RemoteException;
 void cancelAllNotifications(String p,int u)throws RemoteException;
 String ensureForegroundChannel(String p,String id,int u)throws RemoteException;
 abstract class Stub implements IBNotificationManagerService {}
}''',
 SERVICE+'NotificationMigrationChecks.java': r'''package top.niunaijun.blackbox.core.system.notification;
import android.app.*;import android.os.Build;import top.niunaijun.blackbox.BlackBoxCore;
public class NotificationMigrationChecks {
 static final String PKG="test.pkg",OLD="news@black-0",NEW="news@black-test.pkg-0";
 static final String GROUP="updates@black-group-0";
 static int passed;
 static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
 static class Fixture {
  NotificationManager nm=new NotificationManager(); BNotificationManagerService service;
  Fixture(boolean grouped,boolean blocked){
   Build.VERSION.SDK_INT=28;NotificationChannel.failParcel=false;
   NotificationChannel c=new NotificationChannel(OLD,"News",4);c.setSound("tone","attrs");
   c.setVibrationPattern(new long[]{20,30});c.enableVibration(false);c.setShowBadge(true);
   if(grouped){c.setGroup(GROUP);NotificationChannelGroup g=new NotificationChannelGroup(GROUP,"Updates");g.blocked=blocked;nm.groups.put(GROUP,g);}
   nm.channels.put(OLD,c);BlackBoxCore.CONTEXT.manager=nm;service=new BNotificationManagerService();
  }
  void call(String entry)throws Exception {
   switch(entry){
    case "get": service.getNotificationChannel(PKG,"news",0);break;
    case "register": NotificationChannel c=new NotificationChannel("news","News app",4);c.setGroup("updates");service.createNotificationChannel(PKG,c,0);check(c.getId().equals("news"),"caller id restored");check("updates".equals(c.getGroup()),"caller group restored");break;
    case "enqueue":service.enqueueNotificationWithTag(PKG,1,"tag",new Notification("news"),0);break;
    case "fgs":String id=service.ensureForegroundChannel(PKG,"news",0);check(id!=null&&nm.channels.containsKey(id),"FGS receives a real channel");check(!nm.foreground(id),"blocked FGS stays in blocked group even if OS raises importance");break;
    default:throw new AssertionError(entry);
   }
  }
  void protectedGroup(){
   NotificationChannel c=nm.channels.get(NEW);check(c!=null,"scoped channel persisted");
   check(GROUP.equals(c.getGroup()),"migration must retain the actual blocked system group");
   check(nm.groupCreates==0,"must not create an unblocked replacement group");
   check(!nm.isVisible(NEW),"notification remains blocked");check(!c.shouldVibrate(),"muted vibration preserved");
   check("tone".equals(c.getSound()),"sound preference preserved");
  }
 }
 static void test(String name,Throwing test)throws Exception {test.run();passed++;System.out.println("PASS "+name);}
 interface Throwing{void run()throws Exception;}
 public static void main(String[] args)throws Exception {
  for(String entry:new String[]{"get","register","enqueue","fgs"}) {
   test(entry+" retains blocked group",()->{Fixture f=new Fixture(true,true);f.call(entry);f.protectedGroup();});
   test(entry+" creation failure uses legacy",()->{
    Fixture f=new Fixture(true,true);f.nm.rejectCreates=10;f.call(entry);
    check(!f.nm.channels.containsKey(NEW),"failed migration must not create a default channel");
    check(f.nm.groupCreates==0,"must not recreate groups");
    for(NotificationChannel c:f.nm.attempts)check(GROUP.equals(c.getGroup()),"all retries retain group");
    check(f.nm.visible==0,"must not post via ungrouped fallback");
    if(entry.equals("enqueue"))check(OLD.equals(f.nm.lastChannel),"enqueue uses returned legacy id");
   });
  }
  test("FGS importance promotion cannot escape group block",()->{Fixture f=new Fixture(true,true);f.nm.channels.get(OLD).setImportance(0);f.call("fgs");check(f.nm.channels.get(NEW).getImportance()==2,"model exercised Android 9/12 first-FGS promotion");f.protectedGroup();});
  test("field clone fallback retains block",()->{Fixture f=new Fixture(true,true);NotificationChannel.failParcel=true;f.call("enqueue");f.protectedGroup();});
  test("first create failure retries same group",()->{Fixture f=new Fixture(true,true);f.nm.rejectCreates=1;f.call("enqueue");f.protectedGroup();});
  test("silent create failure returns persisted legacy",()->{Fixture f=new Fixture(true,true);f.nm.dropCreates=true;f.call("enqueue");check(OLD.equals(f.nm.lastChannel),"must verify persistence, not trust create return");});
  test("missing legacy group not recreated",()->{Fixture f=new Fixture(true,false);f.nm.groups.clear();f.call("enqueue");check(f.nm.groupCreates==0,"unknown former block must not be replaced with unblocked group");check(OLD.equals(f.nm.lastChannel),"defer migration without changing legacy settings");});
  test("group lookup failure cannot erase block",()->{Fixture f=new Fixture(true,true);f.nm.failGroupLookup=true;f.call("enqueue");f.protectedGroup();});
  test("group-less legacy remains enabled",()->{Fixture f=new Fixture(false,false);f.call("enqueue");check(f.nm.channels.get(NEW).getGroup()==null,"no group invented");check(f.nm.visible==1,"group-less channel not spuriously muted");});
  test("unblocked group retained for future user toggle",()->{Fixture f=new Fixture(true,false);f.call("enqueue");check(f.nm.visible==1,"unblocked stays enabled");f.nm.groups.get(GROUP).blocked=true;f.call("enqueue");check(f.nm.visible==1,"later system toggle applies to migrated channel");});
  test("original group unblock restores notification",()->{Fixture f=new Fixture(true,true);f.call("enqueue");f.nm.groups.get(GROUP).blocked=false;f.call("enqueue");check(f.nm.visible==1,"group can be unblocked normally by user");});
  test("Android Oreo retains existing group",()->{Fixture f=new Fixture(true,false);Build.VERSION.SDK_INT=26;f.call("enqueue");check(GROUP.equals(f.nm.channels.get(NEW).getGroup()),"API 26 compatible");});
  test("registration after migration cannot detach group",()->{Fixture f=new Fixture(true,true);f.call("get");f.call("register");f.protectedGroup();});
  test("registration failure never retries without group",()->{Fixture f=new Fixture(true,true);f.call("get");f.nm.attempts.clear();f.nm.rejectCreates=1;f.call("register");check(f.nm.attempts.size()==1,"must not retry ungrouped");f.protectedGroup();});
  test("existing scoped channel settings win",()->{Fixture f=new Fixture(true,true);NotificationChannel c=new NotificationChannel(NEW,"Previously migrated",0);f.nm.channels.put(NEW,c);f.call("enqueue");check(f.nm.channels.get(NEW).getImportance()==0,"do not overwrite existing user settings");check(f.nm.attempts.isEmpty(),"existing scoped channel not remigrated");});
  test("new install fallback still available",()->{Fixture f=new Fixture(false,false);f.nm.channels.clear();f.call("enqueue");check(f.nm.channels.get(NEW).getImportance()==4,"new channel uses ordinary fallback");});
  test("new grouped channel still creates scoped group",()->{Fixture f=new Fixture(false,false);f.nm.channels.clear();f.call("register");check("updates@black-group-test.pkg-0".equals(f.nm.channels.get(NEW).getGroup()),"new group remains scoped");});
  test("new FGS channel still available",()->{Fixture f=new Fixture(false,false);f.nm.channels.clear();String id=f.service.ensureForegroundChannel(PKG,"news",0);check(NEW.equals(id),"scoped FGS id");check(f.nm.channels.get(id).getImportance()==2,"ordinary FGS LOW");});
  test("restart reads preserved group from system",()->{Fixture f=new Fixture(true,true);f.call("enqueue");f.service=new BNotificationManagerService();f.call("register");f.protectedGroup();});
  test("two packages keep legacy group preference",()->{Fixture f=new Fixture(true,true);f.call("enqueue");f.service.enqueueNotificationWithTag("other.pkg",2,"tag",new Notification("news"),0);check(GROUP.equals(f.nm.channels.get("news@black-other.pkg-0").getGroup()),"shared legacy group preference retained");check(f.nm.visible==0,"both remain blocked");check(f.nm.channels.containsKey(OLD),"legacy preserved");});
  test("cold group listing includes retained group",()->{Fixture f=new Fixture(true,true);f.call("get");f.service=new BNotificationManagerService();java.util.List<NotificationChannelGroup> groups=f.service.getNotificationChannelGroups(PKG,0);check(groups.size()==1&&"updates".equals(groups.get(0).getId()),"referenced legacy group exposed under logical id");check(f.service.getNotificationChannelGroups("unrelated.pkg",0).isEmpty(),"unrelated legacy group not leaked");});
  test("group deletion removes only caller scoped members",()->{Fixture f=new Fixture(true,true);f.call("get");NotificationChannel otherUser=new NotificationChannel("news@black-test.pkg-1","Other user",4);otherUser.setGroup(GROUP);f.nm.channels.put(otherUser.getId(),otherUser);f.service.enqueueNotificationWithTag("other.pkg",2,"tag",new Notification("news"),0);NotificationChannel unrelated=new NotificationChannel("other@black-test.pkg-0","Other",4);f.nm.channels.put(unrelated.getId(),unrelated);f.service.deleteNotificationChannelGroup(PKG,"updates",0);check(!f.nm.channels.containsKey(NEW),"caller member removed");check(f.nm.channels.containsKey(OLD),"shared legacy channel kept");check(f.nm.channels.containsKey("news@black-other.pkg-0"),"other package kept");check(f.nm.channels.containsKey(unrelated.getId()),"different group kept");check(f.nm.channels.containsKey(otherUser.getId()),"other user kept");check(f.nm.groups.get(GROUP).isBlocked(),"shared system group remains blocked");});
  test("ordinary scoped group deletion unchanged",()->{Fixture f=new Fixture(false,false);f.nm.channels.clear();f.call("register");f.service.deleteNotificationChannelGroup(PKG,"updates",0);check(!f.nm.channels.containsKey(NEW),"ordinary member removed");check(!f.nm.groups.containsKey("updates@black-group-test.pkg-0"),"ordinary group removed");});
  System.out.println("PASS "+passed+" notification migration contract regressions");
 }
}''',
}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--service-source', type=pathlib.Path)
    args = parser.parse_args()
    service_source = args.service_source or ROOT / 'Bcore/src/main/java' / SERVICE / 'BNotificationManagerService.java'
    with tempfile.TemporaryDirectory(prefix='muse-notification-test-') as tmp:
        work = pathlib.Path(tmp)
        for name, text in SOURCES.items():
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding='utf-8')
        for name, src in [('BNotificationManagerService.java',service_source),('NotificationRecord.java',ROOT/'Bcore/src/main/java'/SERVICE/'NotificationRecord.java')]:
            shutil.copyfile(src, work/SERVICE/name)
        compiler = [shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
        files = [str(p) for p in sorted(work.rglob('*.java'))]
        subprocess.run(compiler+['-encoding','UTF-8','-d',str(work/'classes')]+files, check=True)
        subprocess.run(['java','-ea','-cp',str(work/'classes'),(SERVICE+'NotificationMigrationChecks').replace('/','.')],check=True)

if __name__ == '__main__':
    main()
