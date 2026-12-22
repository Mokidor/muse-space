package top.niunaijun.blackbox;

/** Guest main thread. Only the first new document in this process waits for
 * startup layout to settle. The original commit and hard deadlines still win. */
final class ColdStartGate {
    private boolean pending = true;
    boolean take(boolean document, boolean fresh, boolean needsChange) {
        if (!pending || !document || !fresh || !needsChange) return false;
        pending = false;
        return true;
    }

    // Negative means fail closed. Never authorize a second action.
    static long waitMillis(long now, long started, long commitBy, long postBy, boolean layout) {
        if (now < started || now >= commitBy || now >= postBy) return -1;
        long age = now - started;
        if (age >= 224 && !layout) return 0;
        if (age >= 640) return -1;
        long delay = age < 224 ? 224-age : 32;
        return delay < Math.min(commitBy,postBy)-now ? delay : -1;
    }
}
