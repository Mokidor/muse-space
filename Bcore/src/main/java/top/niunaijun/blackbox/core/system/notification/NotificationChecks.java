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
        retry_pending, retries_exhausted, process_ended, unknown_caller, app_blocked,
        channel_blocked, channel_failed, received, cancel_after_submit, submitted, submit_failed, cancelled, cleared, cancel_failed
    }
    private static final int MAX = 16;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final ArrayDeque<Entry> queued = new ArrayDeque<>();
    private static boolean writing;
    // Short random labels correlate events only within a server lifetime.
    private static final java.util.Map<Integer,String> aliases = new java.util.HashMap<>();
    private static final class Entry {
        final String alias;
        final long minute;
        final Event event;
        Entry(long minute, Event event, String alias) { this.alias = alias; this.minute = minute; this.event = event; }
    }
    private static File file(Context context) {
        return new File(context.getNoBackupFilesDir(), "notification-checks-v1");
    }

    // A cancel call can succeed even when no row exists. Keep only the latest
    // request of each kind, including pending writes and history from 1.3.13.
    // Failures and delivery events retain their individual chronology.
    private static void append(ArrayDeque<Entry> entries, Entry entry) {
        if (entry.event == Event.cancelled || entry.event == Event.cleared || entry.event == Event.resume_bound ||
                entry.event == Event.cancel_after_submit)
            entries.removeIf(old -> old.event == entry.event && (old.alias.isEmpty() || old.alias.equals(entry.alias)));
        if (entries.size() == MAX) entries.removeFirst();
        entries.addLast(entry);
    }

    public static void record(Event event) { record(event,-1); }

    public static synchronized void record(Event event, int user) {
        String alias = user < 0 ? "" : aliases.computeIfAbsent(user,
                id -> java.util.UUID.randomUUID().toString().substring(0,6));
        append(queued,new Entry(System.currentTimeMillis()/60000L, event,alias));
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
                        out.writeLong(row.minute);
                        out.writeUTF(row.event.name() + (row.alias.isEmpty() ? "" : "/" + row.alias));
                    }
                    out.flush();
                    store.finishWrite(stream);
                } catch (Exception failure) { store.failWrite(stream); }
            } catch (Exception ignored) { /* Diagnostics are best effort. */ }
        }
    }

    private static ArrayDeque<Entry> read(File path) {
        ArrayDeque<Entry> entries = new ArrayDeque<>();
        if (path.length() > 2048) return entries;
        long now = System.currentTimeMillis()/60000L;
        try (DataInputStream in = new DataInputStream(new FileInputStream(path))) {
            int count = in.readInt();
            if (count < 0 || count > MAX) return entries;
            for (int i = 0; i < count; i++) {
                long time = in.readLong();
                String[] parts = in.readUTF().split("/",-1);
                if (parts.length > 2 || (parts.length == 2 && !parts[1].matches("[a-f0-9]{6}"))) continue;
                Event event = Event.valueOf(parts[0]);
                if (time >= now - 1440 && time <= now) append(entries,new Entry(time, event,parts.length == 1 ? "" : parts[1]));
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
    public static void attempted() {
        try (FileOutputStream out = new FileOutputStream(attemptFile(BlackBoxCore.getContext()))) {
            out.write(1);
        } catch (Exception ignored) { }
    }

    public static void ipcFailed() {
        try (FileOutputStream out = new FileOutputStream(ipcFile(BlackBoxCore.getContext()))) {
            out.write(1);
        } catch (Exception ignored) { }
    }

    public static String recent(Context context) {
        ArrayDeque<Entry> entries = read(file(context));
        StringBuilder text = new StringBuilder();
        long now = System.currentTimeMillis()/60000L;
        long failure = ipcFile(context).lastModified()/60000L;
        while (!entries.isEmpty() || failure != 0 && failure <= now && failure >= now-1440) {

            if (text.length() != 0) text.append('\n');
            if (failure > 0 && failure <= now && failure >= now-1440 &&
                    (entries.isEmpty() || entries.peekLast().minute <= failure)) {
                text.append(now-failure).append("m  ipc_failed");
                failure = 0;
                continue;
            }
            Entry e = entries.removeLast();
            text.append(Math.max(0L, now-e.minute)).append("m  ").append(
                    e.event == Event.cancelled ? "cancel_requested" :
                    e.event == Event.cleared ? "clear_requested" : e.event.name());
            if (!e.alias.isEmpty()) text.append(" · ").append(e.alias);
        }
        long attempt = attemptFile(context).lastModified()/60000L;
        if (attempt > 0 && attempt <= now && attempt >= now-1440)
            text.insert(0,"Last app request (any profile) " + (now-attempt) + "m ago\n\n");
        return text.length() == 0 ? "No recent events" : text.toString();
    }
}
