package top.niunaijun.blackbox;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.BadParcelableException;
import android.os.RemoteException;
import android.widget.Toast;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.lang.reflect.Method;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Reflector;

/** A guest text share must retain its original chooser and caller's result channel. */
public final class ShareLaunch {
    private ShareLaunch() {}

    private enum Stage {
        chooser_request, send_request, launch_returned, no_handler, access_denied,
        invalid_parcel, invalid_argument, service_error, launch_error, other_share,
        system_call, system_accepted, system_reused, system_rejected,
        system_returned, system_threw, virtual_route, sender_paused, sender_resumed
    }

    private static boolean implicit(Intent intent) {
        return intent != null && intent.getComponent() == null && intent.getPackage() == null
                && intent.getSelector() == null && intent.getData() == null;
    }

    private static boolean text(Intent intent) {
        return implicit(intent) && Intent.ACTION_SEND.equals(intent.getAction())
                && "text/plain".equalsIgnoreCase(intent.getType())
                && intent.hasExtra(Intent.EXTRA_TEXT) && !intent.hasExtra(Intent.EXTRA_STREAM);
    }

    // Only Android's own implicit chooser wrapping an implicit, plain text SEND.
    // Do not rebuild it, unpack the text, change targets, or grant any access.
    public static boolean systemChooser(Intent intent) {
        if (intent == null || !Intent.ACTION_CHOOSER.equals(intent.getAction())
                || !"com.facebook.aura".equals(BActivityThread.getAppPackageName())) return false;
        try {
            if (!implicit(intent) || intent.hasExtra("_B_|_target_")) return false;
            Object target = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            return target instanceof Intent && text((Intent)target);
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    private static Stage failure(Throwable error) {
        // Reflector and dynamic proxies add checked wrappers. Only peel these
        // wrappers. Do not treat arbitrary application exceptions as denials.
        for (int depth = 0; error != null && depth < 8; depth++) {
            if (error instanceof SecurityException) return Stage.access_denied;
            if (error instanceof ActivityNotFoundException) return Stage.no_handler;
            if (error instanceof BadParcelableException) return Stage.invalid_parcel;
            if (error instanceof IllegalArgumentException) return Stage.invalid_argument;
            if (error instanceof RemoteException) return Stage.service_error;
            if (error.getClass() != Exception.class && !(error instanceof InvocationTargetException)
                    && !(error instanceof UndeclaredThrowableException)) break;
            error = error.getCause();
        }
        return Stage.launch_error;
    }

    // Every execStartActivity overload puts the original Intent in slot 4.
    public static Instrumentation.ActivityResult invoke(Reflector method, Instrumentation base, Object[] args)
            throws Exception {
        Intent intent = (Intent)args[4];
        String action = intent == null ? null : intent.getAction();
        boolean chooser = Intent.ACTION_CHOOSER.equals(action);
        if ((!chooser && !Intent.ACTION_SEND.equals(action))
                || !"com.facebook.aura".equals(BActivityThread.getAppPackageName())) {
            return method.callByCaller(base,args);
        }
        Attempt prior = current.get();
        Attempt attempt = new Attempt(intent);
        current.set(attempt);
        try {
            boolean eligible;
            try { eligible = chooser ? systemChooser(intent) : text(intent); }
            catch (RuntimeException malformed) { eligible = false; }
            attempt.note(!eligible ? Stage.other_share : chooser ? Stage.chooser_request : Stage.send_request);
            try {
                Instrumentation.ActivityResult result = method.callByCaller(base,args);
                attempt.note(Stage.launch_returned);
                Object sender = args[3] instanceof Activity ? args[3] : args[0];
                if (result == null && attempt.accepted && sender instanceof Activity) {
                    senderStarted((Activity)sender,attempt);
                }
                return result;
            } catch (Exception wrapped) {
                Stage reason = failure(wrapped);
                attempt.note(reason);
                if (!eligible || reason == Stage.launch_error) throw wrapped;
                // No re-dispatch, alternative target, or use of the payload.
                try {
                    Toast.makeText(BlackBoxCore.getContext(), "Could not open the share sheet.",
                            Toast.LENGTH_SHORT).show();
                } catch (RuntimeException ignored) {}
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null);
            }
        } finally {
            if (prior == null) current.remove(); else current.set(prior);
        }
    }

    // Match only the exact share inside this instrumentation call. Android's
    // start result is evidence of dispatch, not proof that UI was visible.
    public static Object dispatch(Intent intent, Method method, Object receiver, Object[] args)
            throws Throwable {
        Attempt a = current.get();
        if (a == null || a.intent != intent) return method.invoke(receiver,args);
        a.note(Stage.system_call);
        try {
            Object result = method.invoke(receiver,args);
            int code = result instanceof Integer ? (Integer)result : Integer.MAX_VALUE;
            a.accepted = code == 0 || code == 2 || code == 3;
            a.note(code < 0 ? Stage.system_rejected : code == 0 ? Stage.system_accepted :
                    a.accepted ? Stage.system_reused : Stage.system_returned);
            return result;
        } catch (Throwable error) {
            a.note(Stage.system_threw);
            throw error;
        }
    }

    public static void virtualRoute(Intent intent) {
        Attempt a = current.get();
        if (a != null && a.intent == intent) a.note(Stage.virtual_route);
    }

    private static final ThreadLocal<Attempt> current = new ThreadLocal<>();
    private static volatile int process;
    private static final java.util.concurrent.atomic.AtomicInteger sequence =
            new java.util.concurrent.atomic.AtomicInteger();

    public static void setProcessNumber(int number) {
        process = number > 0 && number <= 999999 ? number : 0;
    }

    private static final class Attempt {
        final int number = 1 + (sequence.getAndIncrement() & 0x7fffffff) % 999999;
        final int owner = process;
        final Intent intent;
        boolean accepted;
        Attempt(Intent intent) { this.intent = intent; }
        void note(Stage stage) { record(stage,owner,number); }
    }

    // No strong reference to the Activity or the Intent survives launch.
    private static WeakReference<Activity> sender;
    private static int senderOwner, senderNumber;
    private static long since;
    private static boolean paused;

    private static synchronized void senderStarted(Activity activity, Attempt attempt) {
        sender = new WeakReference<>(activity);
        senderOwner = attempt.owner;
        senderNumber = attempt.number;
        since = android.os.SystemClock.elapsedRealtime();
        paused = false;
    }

    public static synchronized void lifecycle(Activity activity, boolean resume) {
        if (sender == null || sender.get() != activity) return;
        long age = android.os.SystemClock.elapsedRealtime() - since;
        if (age < 0 || age > (paused ? 120000 : 10000)) { sender = null; return; }
        if (resume && paused) {
            record(Stage.sender_resumed,senderOwner,senderNumber);
            sender = null;
        } else if (!resume && !paused) {
            record(Stage.sender_paused,senderOwner,senderNumber);
            paused = true;
        }
    }

    // Fixed ring in host no-backup storage. No URI, recipient, raw exception,
    // user id, PID or package. Never wait for another process to release a lock.
    private static final int ROWS = 48, SLOT = 64;
    private static File journal(Context ctx) { return new File(ctx.getNoBackupFilesDir(),"share-checks-v1"); }

    private static void record(Stage stage,int owner,int attempt) {
        try (RandomAccessFile out = new RandomAccessFile(journal(BlackBoxCore.getContext()),"rw");
             FileLock lock = out.getChannel().tryLock()) {
            if (lock == null) return;
            int slot = out.length() == 0 ? 0 : out.readUnsignedByte() % ROWS;
            out.seek(1L + slot * SLOT);
            out.writeLong(System.currentTimeMillis());
            out.writeInt(owner);
            out.writeInt(attempt);
            out.writeUTF(stage.name());
            out.seek(0);
            out.writeByte((slot+1)%ROWS);
        } catch (Exception ignored) {}
    }

    public static String diagnostics(Context context) {
        long now = System.currentTimeMillis();
        StringBuilder result = new StringBuilder();
        java.text.SimpleDateFormat stamp = new java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",java.util.Locale.US);
        stamp.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        try (RandomAccessFile in = new RandomAccessFile(journal(context),"r");
             FileLock lock = in.getChannel().tryLock(0,Long.MAX_VALUE,true)) {
            if (lock == null) return "";
            int next = in.readUnsignedByte() % ROWS;
            for (int i = 0; i < ROWS; i++) {
                long offset = 1L + ((next+i)%ROWS)*SLOT;
                if (offset+18 > in.length()) continue;
                in.seek(offset);
                long time = in.readLong();
                int p = in.readInt(), attempt = in.readInt();
                if (time < now-86400000L || time > now || p < 0 || p > 999999 ||
                        attempt < 1 || attempt > 999999 || in.readUnsignedShort() > SLOT-18) continue;
                in.seek(offset+16);
                try {
                    Stage stage = Stage.valueOf(in.readUTF());
                    result.append(stamp.format(new java.util.Date(time))).append("  P")
                            .append(p).append(" A").append(attempt).append(" ").append(stage.name()).append('\n');
                } catch (IllegalArgumentException | java.io.IOException ignored) {}
            }
        } catch (Exception ignored) {}
        return result.toString();
    }
}
