package top.niunaijun.blackboxa.view.main;

import static top.niunaijun.blackbox.DualWatch.*;

/** Main thread only. Both identity tokens are live Binder references, never persisted. */
final class DualState {
    enum Phase { OPENING, CREATED_ONCE, VISIBLE, BACKGROUND, RESTORING, INVALID }
    final int user;
    Phase phase = Phase.OPENING;
    int task = -1;
    Object process, instance;

    DualState(int user) { this.user = user; }

    // Tentative state, kept outside the live slots until the original guest confirms it.
    boolean recover(int id, Object proc, Object owner, DualState peer) {
        if (phase != Phase.OPENING || id < 0 || proc == null || owner == null) return false;
        if (peer != null && peer.phase != Phase.INVALID && (peer.user != user || peer.process != proc
                || peer.instance == owner || peer.task == id)) return false;
        task = id;
        process = proc;
        instance = owner;
        phase = Phase.BACKGROUND;
        return true;
    }

    boolean pending() {
        return phase == Phase.OPENING || phase == Phase.CREATED_ONCE || phase == Phase.RESTORING;
    }

    String invalidate(String reason) {
        phase = Phase.INVALID;
        return reason;
    }

    String accept(int event, int id, int uid, Object proc, Object owner, DualState peer) {
        if (phase == Phase.INVALID) return "ignored";
        if (uid != user || id < 0 || proc == null || owner == null)
            return invalidate("invalid_report");
        if (event == LOST) return invalidate("lost");
        if (phase == Phase.OPENING && event == CREATED) {
            if (peer != null && peer.phase != Phase.INVALID && (peer.user != user || peer.phase != Phase.BACKGROUND
                    || peer.process != proc || peer.instance == owner || peer.task == id))
                return invalidate("pair_mismatch");
            task = id;
            process = proc;
            instance = owner;
            phase = Phase.CREATED_ONCE;
            return "created";
        }
        if (task != id || instance != owner || process != proc)
            return invalidate("changed");
        if (event == RESUMED) {
            boolean restored = phase == Phase.RESTORING;
            phase = Phase.VISIBLE;
            return restored ? "restored" : "resumed";
        }
        if (event == STOPPED && phase == Phase.VISIBLE) {
            phase = Phase.BACKGROUND;
            return "stopped";
        }
        return invalidate("unexpected");
    }

    boolean restore(int selectedUser, int matches, boolean live) {
        if (user != selectedUser || phase != Phase.BACKGROUND || matches != 1 || !live)
            return false;
        phase = Phase.RESTORING;
        return true;
    }
}
