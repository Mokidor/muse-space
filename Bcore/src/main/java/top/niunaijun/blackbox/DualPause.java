package top.niunaijun.blackbox;

import android.os.IBinder;
import android.os.SystemClock;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.UUID;
import top.niunaijun.blackbox.core.env.BEnvironment;

/** One volatile lease in the running daemon. No persistent flag, process stop or task operations. */
public final class DualPause {
    public static final int STATUS = 0, PAUSE = 1, RESUME = 2, CHECK = 3;
    public static final int UNAVAILABLE = -1, REJECTED = -2, OTHER = -3, NOT_BOUND = 0,
            BOUND = 1, PAUSED = 2, EXITED = 3, PENDING = 4, UNSAFE = 5, FAILED = 6, EXPIRED = 7;
    public static final long WINDOW_MS = 30 * 60 * 1000L;
    public final int user, bpid;
    public final String owner;
    private final IBinder process, appThread;
    private volatile boolean lost;
    private final IBinder.DeathRecipient death = () -> lost = true;
    private final DualAudit.Entry[] baseline;
    private final long deadline;

    public DualPause(int user, String owner, int bpid, IBinder process, IBinder appThread,
                     DualAudit.Entry[] baseline) {
        this.user = user;
        this.owner = owner;
        this.bpid = bpid;
        this.process = process;
        this.appThread = appThread;
        this.baseline = baseline.clone();
        deadline = SystemClock.elapsedRealtime() + WINDOW_MS;
    }

    public static boolean owns(int user, String owner) {
        return owner != null && owner.length() == 36 && owner.equals(ownerOf(user));
    }

    // Empty: no dual-task marker yet. Null: corrupt or unreadable. Never create it here.
    public static String ownerOf(int user) {
        if (user < 0) return null;
        File marker = new File(BEnvironment.getUserDir(user), ".mt3-owner");
        if (!marker.exists()) return "";
        try (DataInputStream in = new DataInputStream(new FileInputStream(marker))) {
            String value = new UUID(in.readLong(), in.readLong()).toString();
            return in.read() == -1 ? value : null;
        } catch (Exception e) { return null; }
    }

    public boolean matches(int id, String scope) {
        return user == id && owner.equals(scope) && owns(id, scope);
    }

    public boolean current() { return owns(user, owner); }
    public boolean expired() { return SystemClock.elapsedRealtime() >= deadline; }
    // The separate activity-thread binder already has a death recipient in BProcessManagerService.
    // Merely reading isBinderAlive on the relay's token can otherwise stay stale indefinitely.
    public void watch() throws android.os.RemoteException { process.linkToDeath(death, 0); }

    public void close() {
        try { process.unlinkToDeath(death, 0); } catch (java.util.NoSuchElementException ignored) {}
    }

    public boolean exited() { return lost && !appThread.isBinderAlive(); }

    public boolean unchanged(DualAudit.Entry[] entries) {
        return entries != null && entries.length == 2 && baseline[0].sameEntry(entries[0])
                && baseline[1].sameEntry(entries[1]);
    }

    public static int call(int user, String owner, int operation) {
        try {
            if (!SpaceTrace.enabled() || !owns(user, owner)) return REJECTED;
            return BlackBoxCore.getBActivityManager().getService().dualKeepAlive(user, owner, operation);
        } catch (Exception ignored) { return UNAVAILABLE; }
    }
}
