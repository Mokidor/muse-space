package top.niunaijun.blackbox;

import android.content.Context;
import java.io.File;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** A guest owns this random, private file lock for the lifetime of its process.
 * No clock, PID, process enumeration, Binder ping or outgoing connection is involved. */
public final class DualLife {
    private static FileLock held;
    private static String key;

    private static File path(Context host, String id) {
        if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
        return new File(host.getNoBackupFilesDir(), "mt19-life-" + id);
    }

    // Observing an exit must never acquire a process lock.
    static synchronized String current() {
        return held != null && held.isValid() ? key : null;
    }

    static synchronized String hold() {
        if (held != null) return held.isValid() ? key : null;
        FileChannel ch = null;
        try {
            String id = UUID.randomUUID().toString();
            ch = FileChannel.open(path(BlackBoxCore.getContext(), id).toPath(),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            FileLock lock = ch.tryLock();
            if (lock == null) return null;
            held = lock;
            key = id;
            return id;
        } catch (Exception | LinkageError ignored) {
            return null;
        } finally {
            if (ch != null && held == null) try { ch.close(); } catch (Exception ignored) {}
        }
    }

    public enum State { HELD, RELEASED, UNKNOWN }
    // Probe a pre-existing file only. A missing file never proves death.
    public static synchronized State inspect(Context host, String id) {
        if (id == null) return State.UNKNOWN;
        if (id.equals(key)) return held != null && held.isValid() ? State.HELD : State.UNKNOWN;
        try (FileChannel ch = FileChannel.open(path(host, id).toPath(), StandardOpenOption.WRITE);
             FileLock test = ch.tryLock()) {
            return test == null ? State.HELD : State.RELEASED;
        } catch (Exception | LinkageError ignored) { return State.UNKNOWN; }
    }
}
