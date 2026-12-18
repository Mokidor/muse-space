package top.niunaijun.blackbox;

import android.util.AtomicFile;
import top.niunaijun.blackbox.core.env.BEnvironment;
import java.io.*;
import java.net.URI;
import java.security.MessageDigest;
import java.util.UUID;

/** A launcher route names a pinned source, never a slot or a grant. */
public final class SpacePin {
    public static final String PREFIX = "com.local.musespace.ADD.v1.";
    public static final String MUSE = "com.facebook.aura";
    private SpacePin() {}

    public static boolean accepts(String pkg, String action, String uri) {
        if (!MUSE.equals(pkg) || !"android.intent.action.VIEW".equals(action) || uri == null) return false;
        try {
            URI u = new URI(uri);
            if (!"https".equalsIgnoreCase(u.getScheme()) ||
                    !"agent.meta.ai".equalsIgnoreCase(u.getRawAuthority())) return false;
            String path = u.getRawPath();
            if (path == null || !path.startsWith("/space/")) return false;
            String slug = u.getPath().substring(7);
            if (slug.endsWith("/") && path.endsWith("/")) slug = slug.substring(0,slug.length()-1);
            return !slug.isEmpty() && !".".equals(slug) && !"..".equals(slug)
                    && slug.indexOf('/') < 0 && slug.indexOf('\\') < 0 && slug.indexOf(0) < 0;
        } catch (Exception invalid) { return false; }
    }

    // Same 16-byte marker as 1.2.0. Serialize first creation across the host
    // and virtual process. Reads never create a marker or a virtual user.
    public static synchronized UUID owner(int user, boolean create) throws IOException {
        if (user < 0) throw new IOException();
        File dir = BEnvironment.getUserDir(user);
        if (!dir.isDirectory()) throw new IOException();
        AtomicFile marker = new AtomicFile(new File(dir, ".mt3-owner"));
        if (create && !marker.getBaseFile().exists()) {
            try (RandomAccessFile gate = new RandomAccessFile(new File(dir, ".mt3-owner.lock"), "rw");
                 java.nio.channels.FileLock lock = gate.getChannel().lock()) {
                if (!marker.getBaseFile().exists()) {
                    UUID value = UUID.randomUUID();
                    FileOutputStream out = marker.startWrite();
                    try {
                        DataOutputStream d = new DataOutputStream(out);
                        d.writeLong(value.getMostSignificantBits());
                        d.writeLong(value.getLeastSignificantBits());
                        marker.finishWrite(out);
                    } catch (IOException | RuntimeException e) { marker.failWrite(out); throw e; }
                }
            }
        }
        try (DataInputStream in = new DataInputStream(marker.openRead())) {
            UUID result = new UUID(in.readLong(),in.readLong());
            if (in.read() != -1) throw new IOException();
            return result;
        }
    }

    public static String key(int user, UUID owner, String id, String uri) {
        if (user < 0 || owner == null || id == null || !id.startsWith("b_"+user+"_"+MUSE+"_")
                || !accepts(MUSE,"android.intent.action.VIEW",uri)) throw new IllegalArgumentException();
        try {
            // Hash the original bytes, not URI.getPath(), a label or a normalized slug.
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (String s : new String[]{owner.toString(),id,uri}) {
                byte[] data = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                d.update(java.nio.ByteBuffer.allocate(4).putInt(data.length).array());
                d.update(data);
            }
            StringBuilder out = new StringBuilder(PREFIX).append(user).append('.');
            for (byte v : d.digest()) out.append(Integer.toHexString(256+(v&255)).substring(1));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
