package top.niunaijun.blackbox;

import android.os.Bundle;
import android.os.IBinder;

/** Two volatile references held in the existing private service process. No task launch here. */
public final class DualRelay {
    private final Bundle[] links = new Bundle[2];
    // Session-only links are not part of the A/B authorization or daemon.
    // Keys contain only the user and digest from the verified launcher pin.
    private final java.util.Map<String,Bundle> sessions = new java.util.HashMap<>();

    private boolean setSession(int user, String source, Bundle data) {
        if (user >= 0 && "clear-sessions".equals(source) && data == null) {
            java.util.Iterator<Bundle> it = sessions.values().iterator();
            while (it.hasNext()) if (it.next().getInt("user",-1) == user) it.remove();
            return true;
        }
        if (user < 0 || source == null || !source.matches("com[.]local[.]musespace[.]ADD[.]v1[.]"+user+"[.][a-f0-9]{64}"))
            return false;
        if (data == null) { sessions.remove(source); return true; }
        String key = data.getString("key");
        if (user != data.getInt("user",-1) || !source.equals(data.getString("icon")) ||
            key == null || !key.matches("ms-space-[0-9a-f-]{36}") || data.getInt("task",-1)<0 ||
            !live(data,"process") || !live(data,"instance") || !live(data,"observer")) return false;
        java.util.Iterator<Bundle> it = sessions.values().iterator();
        while (it.hasNext()) {
            Bundle old = it.next();
            if (!live(old,"process") || !live(old,"instance")) {it.remove(); continue;}
            if (!source.equals(old.getString("icon")) && (old.getBinder("instance")==data.getBinder("instance") ||
                    key.equals(old.getString("key")))) return false;
        }
        sessions.put(source,new Bundle(data));
        return true;
    }

    private static boolean live(Bundle b, String key) {
        IBinder token = b.getBinder(key);
        return token != null && token.isBinderAlive();
    }

    public synchronized boolean set(int slot, int user, String icon, Bundle data) {
        if (slot == 2) return setSession(user,icon,data);
        if (slot < 0 || slot >= links.length || user < 0 || icon == null ||
                !icon.startsWith("mt3-" + "AB".charAt(slot) + "-")) return false;
        if (data == null) {
            Bundle old = links[slot];
            if (old != null && icon.equals(old.getString("icon")) && user == old.getInt("user", -1))
                links[slot] = null;
            return true;
        }
        if (data.getInt("task", -1) < 0 || user != data.getInt("user", -1)
                || !icon.equals(data.getString("icon")) || data.getString("action") == null
                || !data.getString("action").startsWith("com.local.musespace.RESTORE." + icon + ".")
                || !live(data, "process") || !live(data, "instance") || !live(data, "observer")) return false;
        Bundle peer = links[1 - slot];
        if (peer != null && live(peer, "process") &&
                peer.getBinder("instance") == data.getBinder("instance")) return false;
        links[slot] = new Bundle(data);
        return true;
    }

    // Confirm that both original documents belong to the daemon connection's process slot.
    public synchronized IBinder pauseProof(int user, String scope, int bpid, DualAudit.Entry[] entries) {
        if (entries == null || entries.length != 2 || bpid < 0) return null;
        for (int i = 0; i < 2; i++) {
            Bundle link = links[i];
            if (link == null || user != link.getInt("user", -1) || !live(link, "process")
                    || !live(link, "instance") || !live(link, "observer")) return null;
            String key = link.getString("key");
            android.content.ComponentName proxy = (android.content.ComponentName) link.getParcelable("proxy");
            if (proxy == null || !("top.niunaijun.blackbox.proxy.ProxyActivity$P" + bpid).equals(proxy.getClassName())
                    && !("top.niunaijun.blackbox.proxy.TransparentProxyActivity$P" + bpid).equals(proxy.getClassName()))
                return null;
            DualAudit.Entry entry = entries[i];
            if (!entry.owner(link.getString("icon"), scope, user) || !entry.action(link.getString("action"))
                    || !entry.card(key, proxy) || !entry.documentForUser(key, user)
                    || !entry.number(key, link.getInt("task", -1))
                    || !"same".equals(entry.reboot(BlackBoxCore.getContext(), link.getString("icon")))) return null;
        }
        if (links[0].getBinder("process") != links[1].getBinder("process") ||
                links[0].getBinder("instance") == links[1].getBinder("instance") ||
                links[0].getInt("task", -1) == links[1].getInt("task", -1)) return null;
        return links[0].getBinder("process");
    }

    public Bundle get(int slot, int user, String icon) {
        if (slot < 0 || slot > 2 || icon == null) return null;
        final Bundle data;
        synchronized (this) {
            data = slot == 2 ? sessions.get(icon) : links[slot];
            if (data == null || user != data.getInt("user", -1) || !icon.equals(data.getString("icon"))
                    || !live(data, "process") || !live(data, "instance")) return null;
        }
        // isBinderAlive can be stale until the first transaction after manager death.
        // Do not hold the registry lock across IPC.
        IBinder old = data.getBinder("observer");
        if (old == null || (old.isBinderAlive() && old.pingBinder())) return null;
        synchronized (this) {
            return (slot == 2 ? sessions.get(icon) : links[slot]) == data ? new Bundle(data) : null;
        }
    }

    public static boolean publish(int slot, int user, String id, Bundle data) {
        try {
            return SpaceTrace.shortcuts() && BlackBoxCore.getBActivityManager().getService()
                    .setDualLink(slot, user, id, data);
        } catch (Exception ignored) { return false; }
    }

    public static Bundle read(int slot, int user, String id) {
        try {
            return SpaceTrace.shortcuts() ? BlackBoxCore.getBActivityManager().getService()
                    .getDualLink(slot, user, id) : null;
        } catch (Exception ignored) { return null; }
    }
}
