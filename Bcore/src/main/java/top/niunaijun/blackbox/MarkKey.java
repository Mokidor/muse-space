package top.niunaijun.blackbox;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Private UI comparison only. A tag is opaque and is never a proof of account or permission. */
public final class MarkKey {
    private MarkKey() {}
    public static final String PAGE = "hatch-space-tab-view";
    public static String alias(String scope) {
        if (!UUID.fromString(scope).toString().equals(scope)) throw new IllegalArgumentException();
        return "MuseSpace.compare.v20." + scope;
    }

    // No fallback key. Only the foreground manager can provision the AndroidKeyStore alias.
    public static SecretKey derive(String scope, String purpose) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey base = (SecretKey) store.getKey(alias(scope), null);
        if (base == null) throw new IllegalStateException();
        return new SecretKeySpec(mac(base,"mt20/" + purpose + "/" + scope, new byte[0]), "HmacSHA256");
    }

    public static byte[] mac(SecretKey key, String domain, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        mac.update(domain.getBytes(StandardCharsets.UTF_8));
        mac.update((byte)0);
        return mac.doFinal(data);
    }
}
