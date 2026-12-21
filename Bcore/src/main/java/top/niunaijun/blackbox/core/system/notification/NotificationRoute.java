package top.niunaijun.blackbox.core.system.notification;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Android keys a notification by (package, tag, id). Keep the original int id. */
public final class NotificationRoute {
    public static String prefix(String pkg, int user) {
        if (user < 0 || pkg == null || pkg.isEmpty() || pkg.indexOf(':') >= 0)
            throw new IllegalArgumentException();
        return "msn1:" + user + ":" + pkg + ":";
    }

    public static String tag(String pkg, int user, String value) {
        String scope = prefix(pkg, user);
        if (value == null) return scope + "none";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            // Exact Java string identity, including unpaired UTF-16 code units.
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                md.update((byte)(c >>> 8));
                md.update((byte)c);
            }
            StringBuilder key = new StringBuilder(scope);
            for (byte b : md.digest()) {
                key.append(Character.forDigit((b >>> 4) & 15,16));
                key.append(Character.forDigit(b & 15,16));
            }
            return key.toString();
        } catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }
}
