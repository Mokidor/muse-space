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
        daemon_started, foreground_failed, daemon_stopped, no_profiles, process_unavailable,
        init_failed, bind_declined, bind_timeout, bind_invalid, bound, disconnected,
        retry_pending, retries_exhausted, process_ended, unknown_caller, app_blocked,
        channel_blocked, channel_failed, submitted, submit_failed, cancelled, cleared, cancel_failed
    }
    private static final int MAX = 16;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final ArrayDeque<Entry> queued = new ArrayDeque<>();
    private static boolean writing;
    private static final class Entry {
        final long minute;
        final Event event;
        Entry(long minute, Event event) { this.minute = minute; this.event = event; }
    }
    private static File file(Context context) {
        return new File(context.getNoBackupFilesDir(), "notification-checks-v1");
    }

    // A cancel call can succeed even when no row exists. Keep only the latest
    // request of each kind, including pending writes and history from 1.3.13.
    // Failures and delivery events retain their individual chronology.
    private static void append(ArrayDeque<Entry> entries, Entry entry) {
        if (entry.event == Event.cancelled || entry.event == Event.cleared)
            entries.removeIf(old -> old.event == entry.event);
        if (entries.size() == MAX) entries.removeFirst();
        entries.addLast(entry);
    }

    public static synchronized void record(Event event) {
        append(queued,new Entry(System.currentTimeMillis()/60000L, event));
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
                        out.writeUTF(row.event.name());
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
                Event event = Event.valueOf(in.readUTF());
                if (time >= now - 1440 && time <= now) append(entries,new Entry(time, event));
            }
        } catch (Exception ignored) { entries.clear(); }
        return entries;
    }

    public static String recent(Context context) {
        ArrayDeque<Entry> entries = read(file(context));
        StringBuilder text = new StringBuilder();
        long now = System.currentTimeMillis()/60000L;
        while (!entries.isEmpty()) {
            Entry e = entries.removeLast();
            if (text.length() != 0) text.append('\n');
            text.append(Math.max(0L, now-e.minute)).append("m  ").append(
                    e.event == Event.cancelled ? "cancel_requested" :
                    e.event == Event.cleared ? "clear_requested" : e.event.name());
        }
        return text.length() == 0 ? "No recent events" : text.toString();
    }
}
