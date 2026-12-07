package com.offlineupi.common.protocol;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Hashing;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * How a bridge phone authenticates an upload: HMAC-SHA256 with its provisioned secret over
 * {@code timestamp + "\n" + sha256hex(body)}. Binding the body hash means a captured signature cannot be
 * reused for different packets.
 */
public final class BridgeAuth {

    public static final String HEADER_BRIDGE_ID = "X-Bridge-Id";
    public static final String HEADER_TIMESTAMP = "X-Bridge-Timestamp";
    public static final String HEADER_SIGNATURE = "X-Bridge-Signature";

    private BridgeAuth() {
    }

    public static String sign(String secret, long timestampMs, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] message = (timestampMs + "\n" + Hashing.sha256Hex(body)).getBytes(StandardCharsets.UTF_8);
            return Base64.getEncoder().encodeToString(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new CryptoException("HMAC unavailable", e);
        }
    }

    /** Constant-time comparison. */
    public static boolean verify(String secret, long timestampMs, byte[] body, String signature) {
        if (signature == null) {
            return false;
        }
        byte[] expected = sign(secret, timestampMs, body).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }
}
