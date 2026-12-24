package top.niunaijun.blackbox.core.system.notification;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import top.niunaijun.blackbox.BlackBoxCore;

/** The server is the only writer. No notification contents, tags, account or profile IDs. */
public final class NotificationChecks {
    public enum Event {
        resume_bind, resume_bound, daemon_started, foreground_failed, daemon_stopped, no_profiles, process_unavailable,
        init_failed, bind_declined, bind_timeout, bind_invalid, bound, disconnected,
        container_kill_attach, container_kill_profile, container_kill_package, container_kill_cleanup,
        native_container, native_graphics, native_runtime, native_system, native_app, native_other, native_unavailable,
        space_claim, main_ended, exit_unknown, exit_crash, exit_native, exit_anr,
        exit_memory, exit_signal, exit_user, exit_self, exit_dependency, exit_other,
        binding_lost, retry_pending, retries_exhausted, process_ended, unknown_caller, app_blocked,
        active, active_late, not_active, snapshot_unavailable, channel_blocked, channel_failed, received, cancel_after_submit, submitted, submit_failed, cancelled, cleared, cancel_failed,
        native_main_thread, native_worker_thread, push_resolved, push_aux_ready, push_aux_failed,
        push_main_missing, push_aux_missing, push_queued, push_unavailable, push_no_match,
        route_main, route_aux, route_other, route_no_match, route_multiple, route_unknown, gms_installed, gms_absent,
        gms_live, gms_not_running, gms_started, gms_ended, gms_sample_live, gms_sample_idle, gms_sample_absent, gms_sample_unknown,
        warm_serial, warm_slow,
        token_route_ready, token_route_none, token_route_other, token_route_unknown,
        token_no_match, token_ineligible, token_running, token_prepared, token_unavailable,
        token_queued, token_missing
    }
    private static final int MAX = 64;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final ArrayDeque<Entry> queued = new ArrayDeque<>();
    private static boolean writing;
    // Short random labels correlate events only within a server lifetime.
    private static final java.util.Map<Integer,String> aliases = new java.util.HashMap<>();
    // Short, service-local sequence independent of caller notification IDs.
    private static int sequence;
    static synchronized Submission received(int user) {
        if (sequence >= 999999) sequence = 0;
        Submission s = new Submission(++sequence);
        record(Event.received,user,s.number);
        return s;
    }
    static final class Submission {
        final String number;
        int importance = -1;
        long last = android.os.SystemClock.elapsedRealtime();
        Submission(int id) { number = "N"+id; }
        private String elapsed() {
            long now = android.os.SystemClock.elapsedRealtime();
            long delta = now-last;
            last = now;
            return delta >= 0 && delta <= 86400000L ? " +" + delta + "ms" : " delay_unknown";
        }
        void submitted(int user) {
            String level = importance >= 0 && importance <= 5 ? " level" + importance : "";
            record(Event.submitted,user,number + elapsed() + level);
        }
        void snapshot(int user, Event event) {
            // Keep the cancellation clock anchored to submit.
            record(event,user,number);
        }
        void cancelled(int user) { record(Event.cancel_after_submit,user,number + elapsed()); }
    }

    private static final class Entry {
        final String alias;
        final long time;
        final String detail;
        final Event event;
        Entry(long time, Event event, String alias, String detail) { this.alias = alias; this.time = time; this.detail = detail; this.event = event; }
    }
    private static File file(Context context) {
        return new File(context.getNoBackupFilesDir(), "notification-checks-v1");
    }

    // A cancel call can succeed even when no row exists. Keep only the latest
    // request of each kind, including pending writes and history from 1.3.13.
    // Failures and delivery events retain their individual chronology.
    private static void append(ArrayDeque<Entry> entries, Entry entry) {
        if (entry.event == Event.cancelled || entry.event == Event.cleared || entry.event == Event.resume_bound ||
                (entry.event == Event.cancel_after_submit && entry.detail.isEmpty()))
            entries.removeIf(old -> old.event == entry.event && (old.alias.isEmpty() || old.alias.equals(entry.alias)));
        if (entries.size() == MAX) entries.removeFirst();
        entries.addLast(entry);
    }

    public static void process(Event event, int user, int number) {
        record(event,user,number > 0 && number <= 999999 ? "P"+number : "");
    }

    public static void signal(int user, int number, int signal) {
        if (signal < 1 || signal > 64 || number < 1 || number > 999999) {
            process(Event.exit_signal,user,number);
            return;
        }
        record(Event.exit_signal,user,"P"+number+" S"+signal);
    }

    private static String signalDetail(String detail) {
        int at = detail.indexOf(" S");
        if (at < 0) return detail;
        int n = Integer.parseInt(detail.substring(at+2));
        String name;
        switch (n) {
            case 4: name = "SIGILL"; break;
            case 5: name = "SIGTRAP"; break;
            case 6: name = "SIGABRT"; break;
            case 7: name = "SIGBUS"; break;
            case 9: name = "SIGKILL"; break;
            case 11: name = "SIGSEGV"; break;
            case 13: name = "SIGPIPE"; break;
            case 15: name = "SIGTERM"; break;
            case 31: name = "SIGSYS"; break;
            default: name = "signal";
        }
        return detail.substring(0,at)+" "+name+"("+n+")";
    }

    public static void record(Event event) { record(event,-1); }

    public static void record(Event event, int user) { record(event,user,""); }

    private static synchronized void record(Event event, int user, String detail) {
        String alias = user < 0 ? "" : aliases.computeIfAbsent(user,
                id -> java.util.UUID.randomUUID().toString().substring(0,6));
        append(queued,new Entry(System.currentTimeMillis(), event,alias,detail));
        if (writing) return;
        writing = true;
        try { WRITER.execute(NotificationChecks::flush); }
        catch (RuntimeException unavailable) { writing = false; }
    }

    private static void flush() {
        while (true) {
            ArrayDeque<Entry> batch;
            synchronized (NotificationChecks.class) {
                if (queued.isEmpty()) { writing = false; return; }
                batch = new ArrayDeque<>(queued);
                queued.clear();
            }
            try {
                File path = file(BlackBoxCore.getContext());
                ArrayDeque<Entry> history = read(path);
                for (Entry entry : batch) append(history,entry);
                AtomicFile store = new AtomicFile(path);
                FileOutputStream stream = store.startWrite();
                try {
                    DataOutputStream out = new DataOutputStream(stream);
                    out.writeInt(history.size());
                    for (Entry row : history) {
                        out.writeLong(-row.time); // Negative millis distinguish new records from legacy minutes
                        out.writeUTF(row.event.name() + (row.alias.isEmpty() ? "" : "/" + row.alias) + (row.detail.isEmpty() ? "" : "/" + row.detail));
                    }
                    out.flush();
                    store.finishWrite(stream);
                } catch (Exception failure) { store.failWrite(stream); }
            } catch (Exception ignored) { /* Diagnostics are best effort. */ }
        }
    }

    private static ArrayDeque<Entry> read(File path) {
        ArrayDeque<Entry> entries = new ArrayDeque<>();
        if (path.length() > 4096) return entries;
        long now = System.currentTimeMillis();
        try (DataInputStream in = new DataInputStream(new FileInputStream(path))) {
            int count = in.readInt();
            if (count < 0 || count > MAX) return entries;
            for (int i = 0; i < count; i++) {
                long raw = in.readLong();
                if (raw == Long.MIN_VALUE || raw > now / 60000L) continue;
                long time = raw < 0 ? -raw : raw*60000L;
                String[] parts = in.readUTF().split("/",-1);
                if (parts.length > 3 || (parts.length >= 2 && !parts[1].matches("[a-f0-9]{6}"))) continue;
                String detail = parts.length == 3 ? parts[2] : "";
                boolean signal = parts[0].equals("exit_signal") &&
                        detail.matches("P[1-9][0-9]{0,5} S([1-9]|[1-5][0-9]|6[0-4])");
                if (!signal && !detail.isEmpty() && !detail.matches("P[1-9][0-9]{0,5}") && !detail.matches("N[1-9][0-9]{0,5}( [+][0-9]{1,8}ms| delay_unknown)?( level[0-5])?")) continue;
                Event event = Event.valueOf(parts[0]);
                if (time >= now - 86400000L && time <= now)
                    append(entries,new Entry(time,event,parts.length == 1 ? "" : parts[1],detail));
            }
        } catch (Exception ignored) { entries.clear(); }
        return entries;
    }

    // A dead service cannot log its own missing IPC. One timestamp only,
    // independent of the server's single-writer history, no notification data.
    private static File ipcFile(Context context) {
        return new File(context.getNoBackupFilesDir(),"notification-ipc-failure");
    }

    // Guest-side timestamp only. No notification fields or user identity.
    // Separate from the server writer so even a dead binder leaves evidence.
    private static File attemptFile(Context context) {
        return new File(context.getNoBackupFilesDir(),"notification-last-attempt");
    }
    // Guest markers use a separate bounded ring. The server history remains
    // single-writer. No Binder calls, message bodies, attributes or extras.
    public enum Client {
        activity_stopped, app_check_on, app_check_off, app_check_error,
        push_receiver, push_service, notify_called, notify_ipc_error,
        push_dynamic, push_bind, push_bound, push_bind_failed, push_receiver_return, push_receiver_error,
        background_15s, background_90s, background_delayed, push_profile_blocked,
        registration_bind, registration_resolved, registration_unresolved, registration_filtered,
        registration_bind_ok, registration_bind_refused, registration_bind_error,
        registration_start, registration_broadcast, registration_response, token_event,
        background_300s, background_90s_late, background_300s_late,
        resume_delegate_restored, back_parked, back_refused, back_changed, back_yielded,
        guest_lifecycle, resume_delegate_late, resume_other_callback, resume_delegate_missed,
        back_rearmed, back_unconfirmed, registration_lookup, registration_no_receiver,
        registration_permission_ok, registration_permission_denied, registration_provider_unverified,
        registration_profile_blocked
    }
    private static volatile int clientProcess;
    private static final int CAP = 48;
    private static final long[] lastClient = new long[Client.values().length];
    public static void identify(String pkg, int process) {
        clientProcess = "com.facebook.aura".equals(pkg) && process > 0 && process <= 999999 ? process : 0;
    }
    // Classify only known API actions. A service bind is not proof of registration.
    public static boolean registration(String action, String target) {
        return "com.google.android.gms".equals(target) &&
            ("com.google.android.c2dm.intent.REGISTER".equals(action) ||
             "com.google.iid.TOKEN_REQUEST".equals(action) ||
             "com.google.android.gms.iid.MessengerCompat".equals(action));
    }
    public static void registrationResult(Object result) {
        client(result instanceof Number && ((Number)result).intValue() > 0 ?
                Client.registration_bind_ok : Client.registration_bind_refused);
    }
    public static boolean registrationBroadcast(String action) {
        return "com.google.android.c2dm.intent.REGISTRATION".equals(action) ||
                "com.google.android.c2dm.intent.REGISTER".equals(action) ||
                "com.google.iid.TOKEN_REQUEST".equals(action);
    }
    public static boolean isPush(String action) {
        return "com.google.android.c2dm.intent.RECEIVE".equals(action) ||
                "com.google.firebase.MESSAGING_EVENT".equals(action);
    }
    public static void delivery(String action, boolean service) {
        if ("com.google.android.c2dm.intent.REGISTRATION".equals(action)) client(Client.registration_response);
        if ("com.google.firebase.INSTANCE_ID_EVENT".equals(action) ||
                "com.google.firebase.messaging.NEW_TOKEN".equals(action)) client(Client.token_event);
        if (isPush(action))
            client(service ? Client.push_service : Client.push_receiver);
    }
    public static void client(Client event) {
        int number = clientProcess;
        if (number == 0) return;
        try {
            long time = System.currentTimeMillis();
            int code = event.ordinal();
            synchronized (lastClient) {
                long elapsed = time - lastClient[code];
                if (elapsed >= 0 && elapsed < 1000) return;
                lastClient[code] = time;
            }
            WRITER.execute(() -> {
                try (RandomAccessFile data = new RandomAccessFile(clientFile(BlackBoxCore.getContext()),"rw");
                     java.nio.channels.FileLock lock = data.getChannel().tryLock()) {
                    if (lock == null) return;
                    int at = data.length() >= 4 ? data.readInt() : 0;
                    if (at < 0 || at >= CAP) at = 0;
                    data.seek(4L+16L*at);
                    data.writeLong(time);
                    data.writeInt(number);
                    data.writeInt(code);
                    data.seek(0);
                    data.writeInt((at+1)%CAP);
                } catch (Exception | LinkageError ignored) {}
            });
        } catch (RuntimeException | LinkageError ignored) {}
    }
    private static File clientFile(Context ctx) {
        return new File(ctx.getNoBackupFilesDir(),"notification-guest-v1");
    }
    private static String guestReport(Context ctx) {
        long now = System.currentTimeMillis();
        try (RandomAccessFile data = new RandomAccessFile(clientFile(ctx),"r");
             java.nio.channels.FileLock lock = data.getChannel().tryLock(0,Long.MAX_VALUE,true)) {
            if (lock == null) return "";
            int at = data.readInt();
            if (at < 0 || at >= CAP) return "";
            StringBuilder result = new StringBuilder();
            Client[] events = Client.values();
            int count = 0;
            for (int i=1; i<=CAP && count<32; i++) {
                long pos = 4L+16L*((CAP+at-i)%CAP);
                if (data.length() < pos+16) continue;
                data.seek(pos);
                long time = data.readLong();
                int number = data.readInt(), code = data.readInt();
                if (time <= now-86400000L || time>now || number<1 || number>999999 ||
                        code<0 || code>=events.length) continue;
                if (count++ == 0) result.append("\n\nGuest checks · newest recorded first");
                result.append("\n").append(stamp(now,time,true)).append("  P")
                        .append(number).append(" ").append(events[code].name());
            }
            return result.toString();
        } catch (Exception | LinkageError ignored) { return ""; }
    }

    public static void attempted() {
        client(Client.notify_called);
        try (FileOutputStream out = new FileOutputStream(attemptFile(BlackBoxCore.getContext()))) {
            out.write(1);
        } catch (Exception ignored) { }
    }

    private static File setupFile(Context context) {
        return new File(context.getNoBackupFilesDir(),"notification-channel-ipc-failure");
    }
    public static void setupFailed() {
        try (FileOutputStream out = new FileOutputStream(setupFile(BlackBoxCore.getContext()))) {
            out.write(1);
        } catch (Exception ignored) { }
    }

    public static void ipcFailed() {
        client(Client.notify_ipc_error);
        try (FileOutputStream out = new FileOutputStream(ipcFile(BlackBoxCore.getContext()))) {
            out.write(1);
        } catch (Exception ignored) { }
    }

    public static String recent(Context context) { return render(context,false); }
    public static String diagnostics(Context context) { return render(context,true) + guestReport(context); }
    private static String stamp(long now,long time,boolean precise) {
        if (!precise) return Math.max(0L,now/60000L-time/60000L)+"m";
        java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",java.util.Locale.US);
        date.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return date.format(new java.util.Date(time));
    }
    private static String render(Context context, boolean precise) {
        ArrayDeque<Entry> entries = read(file(context));
        if (!precise) while (entries.size() > 16) entries.removeFirst();
        StringBuilder text = new StringBuilder();
        long now = System.currentTimeMillis();
        long failure = ipcFile(context).lastModified();
        if (failure <= 0 || failure > now || failure < now-86400000L) failure = 0;
        while (!entries.isEmpty() || failure != 0) {
            if (text.length() != 0) text.append('\n');
            if (failure != 0 && (entries.isEmpty() || entries.peekLast().time <= failure)) {
                text.append(stamp(now,failure,precise)).append("  ipc_failed");
                failure = 0;
                continue;
            }
            Entry e = entries.removeLast();
            text.append(stamp(now,e.time,precise)).append("  ").append(
                    e.event == Event.cancelled ? "cancel_requested" :
                    e.event == Event.cleared ? "clear_requested" : e.event.name());
            if (!e.alias.isEmpty()) text.append(" · ").append(e.alias);
            if (precise && !e.detail.isEmpty()) text.append(" ").append(e.event == Event.exit_signal ? signalDetail(e.detail) : e.detail);
        }
        long setup = setupFile(context).lastModified();
        if (setup > 0 && setup <= now && setup >= now-86400000L)
            text.insert(0,"Last channel_ipc_failed (any profile) " + stamp(now,setup,precise) +
                    (precise ? "" : " ago") + "\n");
        long attempt = attemptFile(context).lastModified();
        if (attempt > 0 && attempt <= now && attempt >= now-86400000L)
            text.insert(0,"Last app request (any profile) " + stamp(now,attempt,precise) +
                    (precise ? "" : " ago") + "\n\n");
        return text.length() == 0 ? "No recent events" : text.toString();
    }
}
