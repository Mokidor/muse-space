package top.niunaijun.blackbox;

import android.os.IBinder;
import android.os.RemoteException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** A one-shot signal for the exact remote binder. Callbacks run on the owner's queue.
 * Death is strictly a cancellation signal, never permission to start a task. */
public final class GuestWatch implements IBinder.DeathRecipient, AutoCloseable {
    private final IBinder remote;
    private final Executor queue;
    private final AtomicBoolean posted = new AtomicBoolean();
    private volatile Runnable action;

    private GuestWatch(IBinder remote, Executor queue, Runnable action) {
        this.remote = remote;
        this.queue = queue;
        this.action = action;
    }
    public static GuestWatch start(IBinder remote, Executor queue, Runnable action) {
        GuestWatch w = new GuestWatch(remote, queue, action);
        try {
            remote.linkToDeath(w, 0);
            if (!remote.isBinderAlive()) w.binderDied();
        } catch (RemoteException gone) {
            w.binderDied();
        } catch (RuntimeException unsupported) {
            w.close(); // owner retains its normal deadline or service connection
            return null;
        }
        return w;
    }
    @Override public void binderDied() {
        if (!posted.compareAndSet(false, true)) return;
        try {
            queue.execute(() -> {
                Runnable task = action;
                if (task != null) task.run();
            });
        } catch (RuntimeException shutdown) { close(); }
    }
    @Override public void close() {
        action = null;
        try { remote.unlinkToDeath(this, 0); } catch (RuntimeException ignored) {}
    }
}
