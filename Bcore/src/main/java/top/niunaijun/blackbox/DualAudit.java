package top.niunaijun.blackbox;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.AtomicFile;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.WeakHashMap;
import top.niunaijun.blackbox.app.BActivityThread;

/** Opt-in observation only. No launch or link APIs, and no saved-state object is accepted. */
public final class DualAudit {
    private static final int VERSION = 1;
    private static final String FILE = "mt5-task-comparison";
    private static final WeakHashMap<Intent, Stamp> pending = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Stamp> owners = new WeakHashMap<>();

    private static byte[] hash(String tag, String... values) {
        try {
            MessageDigest h = MessageDigest.getInstance("SHA-256");
            h.update(tag.getBytes(StandardCharsets.UTF_8));
            for (String s : values) {
                h.update((byte)0);
                h.update(s.getBytes(StandardCharsets.UTF_8));
            }
            return h.digest();
        } catch (Exception e) { throw new IllegalStateException(); }
    }

    private static boolean valid(String key, ComponentName proxy) {
        return proxy != null && key != null && key.matches("ms-dual-[a-f0-9-]{36}");
    }

    private static byte[] document(String key, ComponentName proxy) {
        return hash("document", key, proxy.flattenToString());
    }

    private static int boot(Context host) {
        try { return Settings.Global.getInt(host.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (Exception ignored) { return -1; }
    }

    /** Only comparison hashes of container-generated metadata, never a route or permission. */
    public static final class Entry {
        private final byte[] owner, action, doc, userDoc, task, boot;
        private Entry(byte[] owner, byte[] action, byte[] doc, byte[] userDoc, byte[] task, byte[] boot) {
            this.owner = owner;
            this.action = action;
            this.doc = doc;
            this.userDoc = userDoc;
            this.task = task;
            this.boot = boot;
        }
        public boolean owner(String icon, String scope, int user) {
            return Arrays.equals(owner, hash("owner", icon, scope, Integer.toString(user)));
        }
        public boolean action(String target) {
            return target != null && target.startsWith("com.local.musespace.RESTORE.mt3-")
                    && Arrays.equals(action, hash("action", target));
        }
        public boolean card(String key, ComponentName proxy) {
            return valid(key, proxy) && Arrays.equals(doc, document(key, proxy));
        }
        public boolean documentForUser(String key, int user) {
            return key != null && key.startsWith("ms-dual-") &&
                    Arrays.equals(userDoc, hash("userDoc", key, Integer.toString(user)));
        }
        public boolean sameEntry(Entry other) {
            return other != null && Arrays.equals(owner, other.owner) && Arrays.equals(action, other.action)
                    && Arrays.equals(doc, other.doc) && Arrays.equals(userDoc, other.userDoc)
                    && Arrays.equals(task, other.task) && Arrays.equals(boot, other.boot);
        }
        public boolean number(String key, int id) {
            return id >= 0 && Arrays.equals(task, hash("task", key, Integer.toString(id)));
        }
        public String reboot(Context host, String icon) {
            int current = DualAudit.boot(host);
            if (current < 0 || Arrays.equals(boot, new byte[32])) return "unknown";
            return Arrays.equals(boot, hash("boot", icon, Integer.toString(current))) ? "same" : "changed";
        }
        private void write(DataOutputStream out) throws IOException {
            for (byte[] field : new byte[][]{owner, action, doc, userDoc, task, boot}) out.write(field);
        }
        private static Entry read(DataInputStream in) throws IOException {
            byte[][] v = new byte[6][32];
            for (byte[] f : v) in.readFully(f);
            return new Entry(v[0], v[1], v[2], v[3], v[4], v[5]);
        }
    }

    public static Entry capture(Context host, String icon, String scope, int user, String action,
                                String key, ComponentName proxy, int id) {
        if (!SpaceTrace.shortcuts() || !valid(key, proxy) || id < 0 || user < 0
                || !action.startsWith("com.local.musespace.RESTORE." + icon + "."))
            throw new IllegalArgumentException();
        int boot = boot(host);
        return new Entry(hash("owner", icon, scope, Integer.toString(user)), hash("action", action),
                document(key, proxy), hash("userDoc", key, Integer.toString(user)),
                hash("task", key, Integer.toString(id)),
                boot < 0 ? new byte[32] : hash("boot", icon, Integer.toString(boot)));
    }

    private static File file(Context host) { return new File(host.getNoBackupFilesDir(), FILE); }

    public static void save(Context host, Entry a, Entry b) throws IOException {
        if (!SpaceTrace.shortcuts() || Arrays.equals(a.doc, b.doc) || Arrays.equals(a.action, b.action))
            throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        a.write(out);
        b.write(out);
        byte[] body = bytes.toByteArray();
        try { out.write(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (Exception e) { throw new IOException(); }
        AtomicFile f = new AtomicFile(file(host));
        FileOutputStream stream = f.startWrite();
        try {
            stream.write(bytes.toByteArray());
            f.finishWrite(stream);
        } catch (Exception e) {
            f.failWrite(stream);
            throw new IOException();
        }
        if (load(host) == null) throw new IOException();
    }

    public static Entry[] load(Context host) {
        if (!SpaceTrace.shortcuts()) return null;
        try {
            File f = file(host);
            if (!f.isFile()) return null;
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                byte[] body = new byte[4 + 12 * 32], checksum = new byte[32];
                in.readFully(body);
                in.readFully(checksum);
                if (in.read() != -1 || !Arrays.equals(checksum, MessageDigest.getInstance("SHA-256").digest(body)))
                    return null;
                DataInputStream source = new DataInputStream(new ByteArrayInputStream(body));
                if (source.readInt() != VERSION) return null;
                Entry a = Entry.read(source), b = Entry.read(source);
                return Arrays.equals(a.doc, b.doc) ? null : new Entry[]{a, b};
            }
        } catch (Exception ignored) { return null; }
    }

    public static void clear(Context host) throws IOException {
        if (!SpaceTrace.shortcuts()) return;
        new AtomicFile(file(host)).delete();
        if (file(host).exists()) throw new IOException();
    }

    private static final class Stamp {
        final byte[] doc, userDoc, task;
        final int id;
        boolean awaitingFirstResume;
        Stamp(String key, ComponentName component, int id, int user) {
            this.doc = document(key, component);
            this.id = id;
            this.userDoc = hash("userDoc", key, Integer.toString(user));
            this.task = hash("task", key, Integer.toString(id));
        }
        int slot() {
            Entry[] entries = load(BlackBoxCore.getContext());
            if (entries != null) for (int i = 0; i < entries.length; i++) {
                if (Arrays.equals(doc, entries[i].doc) && Arrays.equals(userDoc, entries[i].userDoc)) return i;
            }
            return -1;
        }
    }

    private static void event(int slot, String kind) {
        Log.i("MuseAudit", "slot=" + "AB".charAt(slot) + " event=" + kind);
    }

    // Observe only the diagnostic wrapper's random document identity. Do not read any extras.
    public static void wrapper(Intent wrapper, boolean hasInfo, boolean hasTarget, boolean hasRecord,
                               boolean guestUnbound) {
        try {
            if (!SpaceTrace.shortcuts() || Build.VERSION.SDK_INT < 29 ||
                    !valid(wrapper.getIdentifier(), wrapper.getComponent())) return;
            Entry[] entries = load(BlackBoxCore.getContext());
            if (entries == null) return;
            for (int i=0; i<2; i++) if (entries[i].card(wrapper.getIdentifier(), wrapper.getComponent())) {
                event(i, !hasInfo ? "wrapper_no_info" : !hasTarget ? "wrapper_no_target" :
                        !hasRecord ? "wrapper_no_record" : guestUnbound ? "wrapper_unbound" : "wrapper_bound");
                if (!hasInfo && retained(wrapper)) {
                    // Presence only. A record here does not imply a live Binder.
                    event(i, hasTarget ? "wrapper_target_present" : "wrapper_target_absent");
                    event(i, hasRecord ? "wrapper_record_present" : "wrapper_record_absent");
                }
            }
        } catch (Exception ignored) { }
    }

    // A/B owns all retained recovery documents. Other Space windows are
    // session-only, but need the same observer handoff and replay protection.
    public static boolean managed(String key) {
        return key != null && (key.startsWith("ms-dual-") || key.startsWith("ms-space-"));
    }

    // A retained, empty document must never fall through to a new launcher or a proxy resend.
    public static boolean retained(Intent intent) {
        return SpaceTrace.shortcuts() && Build.VERSION.SDK_INT >= 29 && intent != null
                && managed(intent.getIdentifier())
                && (intent.getIdentifier().startsWith("ms-space-") ||
                    (intent.getFlags() & Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS) != 0);
    }

    public static boolean canDispatch(Intent wrapper, int user, String pkg, boolean hasTarget,
                                      boolean liveRecord, boolean bound) {
        if (!retained(wrapper)) return true;
        try {
            if (!hasTarget || !liveRecord || !"com.facebook.aura".equals(pkg) || user < 0 ||
                    (bound && (user != BActivityThread.getUserId() ||
                            !pkg.equals(BActivityThread.getAppPackageName())))) return false;
            Entry[] entries = load(BlackBoxCore.getContext());
            String key = wrapper.getIdentifier();
            if (entries != null) for (Entry e : entries) {
                if (e.card(key, wrapper.getComponent()) && !e.documentForUser(key, user)) return false;
            }
            return true;
        } catch (Exception ignored) { return false; }
    }

    public static void shell(Intent wrapper, boolean hasState) {
        try {
            Entry[] entries = load(BlackBoxCore.getContext());
            if (entries == null) return;
            for (int i=0; i<2; i++) if (entries[i].card(wrapper.getIdentifier(), wrapper.getComponent())) {
                event(i, hasState ? "shell_state_present" : "shell_state_absent");
                event(i, "wrapper_shell_finish");
            }
        } catch (Exception ignored) { }
    }

    // Weak identity association for the ActivityThread delivery only. No target fields inspected.
    public static void associate(Intent wrapper, Intent target, int taskId, int user) {
        try {
            if (!SpaceTrace.shortcuts() || Build.VERSION.SDK_INT < 29 || target == null || taskId < 0 ||
                    !valid(wrapper.getIdentifier(), wrapper.getComponent()) ||
                    !"com.facebook.aura".equals(BActivityThread.getAppPackageName())
                    || user != BActivityThread.getUserId()) return;
            Stamp stamp = new Stamp(wrapper.getIdentifier(), wrapper.getComponent(), taskId, user);
            pending.put(target, stamp);
            int slot = stamp.slot();
            if (slot >= 0) event(slot, "wrapper_dispatch");
        } catch (Exception ignored) { }
    }

    public enum Phase { CREATE_RETURN, SAVE_RETURN, RESTORE_RETURN, RESUME_RETURN, DESTROY }
    public static void create(Activity activity, boolean hasState) {
        try {
            if (pending.isEmpty() || !activity.getClass().getName().endsWith(".AuraMainActivity")) return;
            Stamp stamp = pending.remove(activity.getIntent());
            if (stamp == null || activity.getTaskId() != stamp.id || !activity.isTaskRoot()) return;
            owners.put(activity, stamp);
            Entry[] entries = load(BlackBoxCore.getContext());
            if (entries == null) return;
            for (int i=0; i<2; i++) {
                if (!Arrays.equals(stamp.doc, entries[i].doc) || !Arrays.equals(stamp.userDoc, entries[i].userDoc)) continue;
                stamp.awaitingFirstResume = true;
                event(i, Arrays.equals(stamp.task, entries[i].task) ? "root_same_number" : "root_changed_number");
                event(i, hasState ? "create_state_present" : "create_state_absent");
            }
        } catch (Exception ignored) { }
    }

    public static void phase(Activity activity, Phase phase) {
        try {
            if (owners.isEmpty()) return;
            Stamp stamp = phase == Phase.DESTROY ? owners.remove(activity) : owners.get(activity);
            if (stamp == null) return;
            int slot = stamp.slot();
            if (slot >= 0) {
                if (phase == Phase.RESUME_RETURN) {
                    event(slot, stamp.awaitingFirstResume ? "resume_after_create" : "resume_existing");
                    stamp.awaitingFirstResume = false;
                }
                event(slot, phase.name().toLowerCase(java.util.Locale.ROOT));
            }
        } catch (Exception ignored) { }
    }
}
