package top.niunaijun.blackboxa.view.main;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.util.UUID;
import top.niunaijun.blackbox.SpacePin;

/** Only durable icon identity and virtual user ownership. Never a restore authorization. */
final class DualLedger {
    private static final int VERSION = 3;
    final int index, user;
    final UUID scope;
    final String id;
    // A native-only slot has no second, generated desktop icon. An alias
    // additionally requires the original A/B shortcut to remain pinned.
    final boolean primary;
    final String source, bound;
    private final UUID icon;

    private DualLedger(int slot, int user, UUID scope, UUID icon) {
        this(slot,user,scope,icon,false,null,null);
    }

    private DualLedger(int slot,int user,UUID scope,UUID icon,boolean primary,String source,String bound) {
        this.primary = primary;
        this.source = source;
        this.bound = bound;
        this.icon = icon;
        this.index = slot;
        this.user = user;
        this.scope = scope;
        this.id = "mt3-" + "AB".charAt(slot) + "-" + icon;
    }

    private static AtomicFile file(Context context, int index) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "mt3-" + "AB".charAt(index)));
    }

    private static void write(AtomicFile file, byte[] bytes) throws IOException {
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(bytes);
            file.finishWrite(stream);
        } catch (IOException | RuntimeException e) {
            file.failWrite(stream);
            throw e;
        }
    }

    // Virtual user numbers can be reused. This marker is outside Muse's data and disappears
    // with the virtual user's directory. Never create a user or a marker during a click.
    static synchronized UUID scope(int user, boolean create) throws IOException {
        return SpacePin.owner(user, create);
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void put(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    static synchronized DualLedger read(Context host, int index) throws IOException {
        AtomicFile f = file(host, index);
        if (!f.getBaseFile().exists()) return null;
        try (DataInputStream in = new DataInputStream(f.openRead())) {
            int version = in.readInt();
            if ((version != VERSION && version != 4) || in.readInt() != index) throw new IOException();
            int user = in.readInt();
            DualLedger result = new DualLedger(index, user, uuid(in), uuid(in));
            if (version == 4) {
                boolean primary = in.readBoolean();
                String source = in.readUTF(), bound = in.readUTF();
                if (!source.startsWith(SpacePin.PREFIX + user + ".") ||
                        !bound.startsWith(DualBinding.prefix(result.id))) throw new IOException();
                result = new DualLedger(index,user,result.scope,result.icon,primary,source,bound);
            }
            if (user < 0 || in.read() != -1) throw new IOException();
            return result;
        }
    }

    boolean ownedBy(int selected, UUID owner) {
        return user == selected && scope.equals(owner);
    }

    static synchronized DualLedger reserve(Context host, int index, int user, UUID owner) throws IOException {
        if (!scope(user, false).equals(owner)) throw new IOException();
        DualLedger prior = read(host, index);
        if (prior != null) {
            if (!prior.ownedBy(user, owner)) throw new IOException();
            return prior;
        }
        DualLedger other = read(host, 1 - index);
        if (other != null && !other.ownedBy(user, owner)) throw new IOException();
        UUID icon = UUID.randomUUID();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        out.writeInt(index);
        out.writeInt(user);
        put(out, owner);
        put(out, icon);
        write(file(host, index), bytes.toByteArray());
        DualLedger saved = read(host, index);
        if (saved == null || !saved.ownedBy(user, owner)
                || !saved.id.equals(new DualLedger(index, user, owner, icon).id)) throw new IOException();
        return saved;
    }

    static synchronized DualLedger link(Context host,DualLedger icon,String source,
                                        String action,boolean primary) throws IOException {
        DualLedger cur = read(host,icon.index), peer = read(host,1-icon.index);
        if (cur == null || !cur.id.equals(icon.id) || !cur.ownedBy(icon.user,icon.scope)
                || !scope(icon.user,false).equals(icon.scope)
                || !source.startsWith(SpacePin.PREFIX + icon.user + ".")
                || !action.startsWith(DualBinding.prefix(icon.id))
                || (cur.source != null && (!source.equals(cur.source) || primary != cur.primary))
                || (peer != null && (!peer.ownedBy(icon.user,icon.scope) || source.equals(peer.source))))
            throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(4);
        out.writeInt(icon.index);
        out.writeInt(icon.user);
        put(out,icon.scope);
        put(out,icon.icon);
        out.writeBoolean(primary);
        out.writeUTF(source);
        out.writeUTF(action);
        write(file(host,icon.index),bytes.toByteArray());
        DualLedger saved = read(host,icon.index);
        if (saved == null || !source.equals(saved.source) || !action.equals(saved.bound)
                || saved.primary != primary || !saved.id.equals(icon.id)) throw new IOException();
        return saved;
    }

    static synchronized void forget(Context host, int index) throws IOException {
        AtomicFile f = file(host, index);
        f.delete();
        if (f.getBaseFile().exists()) throw new IOException();
    }
}
