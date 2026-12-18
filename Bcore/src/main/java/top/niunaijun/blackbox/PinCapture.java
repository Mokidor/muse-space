package top.niunaijun.blackbox;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.*;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.view.Display;
import android.view.View;

import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import top.niunaijun.blackbox.app.BActivityThread;

/** Pin-time observation. No navigation, background polling, text matching or launcher callback replacement. */
public final class PinCapture {
    private PinCapture() {}
    public static final String EXTRA = "com.local.musespace.FIRST.v1";
    private static volatile WeakReference<Activity> top = new WeakReference<>(null);

    static void lifecycle(Activity a, int phase) {
        if (phase == DualWatch.RESUMED) {
            top = new WeakReference<>(a.getClass().getName().endsWith(".AuraMainActivity") ? a : null);
        } else if (top.get() == a) top = new WeakReference<>(null);
    }

    public static String scope(int user) throws IOException {
        return UUID.nameUUIDFromBytes(("space-recovery-v1/"+SpacePin.owner(user,false))
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    // Both the manager and guest share the app UID. Serialize first provisioning;
    // never rotate an existing key or fall back to a key in app storage.
    public static synchronized void ensure(Context app,String scope) throws Exception {
        String alias=MarkKey.alias(scope);
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(alias)) return;
        try (RandomAccessFile gate=new RandomAccessFile(new File(app.getNoBackupFilesDir(),
                "space-key-"+scope+".lock"),"rw");
             java.nio.channels.FileLock lock=gate.getChannel().lock()) {
            if (store.containsAlias(alias)) return;
            KeyGenerator generator=KeyGenerator.getInstance("HmacSHA256","AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                    .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build());
            generator.generateKey();
        }
    }

    private static boolean current(WeakReference<Activity> ref,Activity a,View decor,IBinder token,int user) {
        return top==ref && ref.get()==a && SpaceTrace.shortcuts() &&
                user==BActivityThread.getUserId() && SpacePin.MUSE.equals(BActivityThread.getAppPackageName()) &&
                !a.isFinishing() && !a.isDestroyed() && !a.isChangingConfigurations() &&
                !a.isInMultiWindowMode() && !a.isInPictureInPictureMode() && a.hasWindowFocus() &&
                a.getWindow().getDecorView()==decor && decor.getRootView()==decor && decor.isAttachedToWindow() &&
                token!=null && token==decor.getWindowToken() && decor.hasWindowFocus() &&
                decor.getDisplay()!=null && decor.getDisplay().getDisplayId()==Display.DEFAULT_DISPLAY;
    }

    private static byte[] sample(WeakReference<Activity> ref,SecretKey key,int user) throws Exception {
        Activity a=ref.get();
        if (a==null || top!=ref) return null;
        View decor=a.getWindow().getDecorView();
        IBinder token=decor.getWindowToken();
        if (!current(ref,a,decor,token,user)) return null;
        return TabProbe.pinSelection(decor,key,()->current(ref,a,decor,token,user));
    }

    private static AtomicFile file(Context app,int user,String source) {
        String prefix=SpacePin.PREFIX+user+".";
        if (!source.startsWith(prefix) || !source.substring(prefix.length()).matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException();
        return new AtomicFile(new File(app.getNoBackupFilesDir(),
                "space-restore-v1-"+user+"-"+source.substring(prefix.length())+".pin"));
    }

    public static void discard(Context app,int user,String source) {
        file(app,user,source).delete();
    }

    // Only called for the original shortcut's exact VIEW payload. Updates may
    // carry an existing nonce forward, but can never sample or create a target.
    public static void decorate(Context app,Intent envelope,String shortcutId,int user,boolean update) {
        if (Build.VERSION.SDK_INT<34 || !SpaceTrace.shortcuts()) return;
        try {
            String source=envelope.getAction();
            WeakReference<Activity> ref=top;
            for (ShortcutInfo info:app.getSystemService(ShortcutManager.class).getPinnedShortcuts()) {
                if (!shortcutId.equals(info.getId())) continue;
                Intent old=info.getIntent();
                if (old!=null && source.equals(old.getAction()) && info.isEnabled() && !info.isImmutable()) {
                    String nonce=old.getStringExtra(EXTRA);
                    if (nonce!=null && UUID.fromString(nonce).toString().equals(nonce))
                        envelope.putExtra(EXTRA,nonce);
                }
                return;
            }
            if (update || ref.get()==null) return;
            String scope=scope(user);
            ensure(app,scope);
            SecretKey tags=MarkKey.derive(scope,"tags");
            byte[] body;
            if (Looper.myLooper()==Looper.getMainLooper()) body=sample(ref,tags,user);
            else {
                FutureTask<byte[]> task=new FutureTask<>(()->sample(ref,tags,user));
                Handler main=new Handler(Looper.getMainLooper());
                if (!main.postDelayed(task,0L)) return;
                try { body=task.get(450,TimeUnit.MILLISECONDS); }
                finally { task.cancel(false); main.removeCallbacks(task); }
            }
            if (body==null || top!=ref || body.length!=64 || !scope.equals(scope(user))) return;
            String nonce=UUID.randomUUID().toString();
            byte[] mac=MarkKey.mac(MarkKey.derive(scope,"pin"),source+"/"+nonce,body);
            AtomicFile dest=file(app,user,source);
            FileOutputStream out=dest.startWrite();
            try { out.write(body); out.write(mac); dest.finishWrite(out); }
            catch (Exception e) { dest.failWrite(out); throw e; }
            envelope.putExtra(EXTRA,nonce);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (Exception | LinkageError ignored) { /* The existing shortcut still works. */ }
    }

    // Only given a current system pin by the manager. Never use the incoming click extras.
    public static byte[] read(Context app,int user,String source,ShortcutInfo pin) throws Exception {
        Intent target=pin.getIntent();
        if (target==null || !source.equals(target.getAction()) || !pin.isEnabled() || pin.isImmutable()) return null;
        String nonce=target.getStringExtra(EXTRA);
        if (nonce==null || !UUID.fromString(nonce).toString().equals(nonce)) return null;
        AtomicFile dest=file(app,user,source);
        if (!dest.getBaseFile().isFile()) return null;
        byte[] body=new byte[64],mac=new byte[32];
        try (DataInputStream input=new DataInputStream(dest.openRead())) {
            input.readFully(body); input.readFully(mac);
            if (input.read()!=-1) return null;
        }
        if (MessageDigest.isEqual(Arrays.copyOfRange(body,0,32),Arrays.copyOfRange(body,32,64))) return null;
        return MessageDigest.isEqual(mac,MarkKey.mac(MarkKey.derive(scope(user),"pin"),
                source+"/"+nonce,body)) ? body : null;
    }
}
