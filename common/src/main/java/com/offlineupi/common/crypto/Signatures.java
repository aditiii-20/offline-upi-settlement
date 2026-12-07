package com.offlineupi.common.crypto;

import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Base64;

/** Ed25519 signing. Device keys and the server's voucher key both use it. */
public final class Signatures {

    private Signatures() {
    }

    public static byte[] sign(PrivateKey key, byte[] message) {
        try {
            Signature signature = Signature.getInstance(Keys.ED25519);
            signature.initSign(key);
            signature.update(message);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Signing failed", e);
        }
    }

    public static String signBase64(PrivateKey key, byte[] message) {
        return Base64.getEncoder().encodeToString(sign(key, message));
    }

    /** Returns false for a wrong or malformed signature; never throws for attacker-controlled input. */
    public static boolean verify(PublicKey key, byte[] message, byte[] signatureBytes) {
        try {
            Signature signature = Signature.getInstance(Keys.ED25519);
            signature.initVerify(key);
            signature.update(message);
            return signature.verify(signatureBytes);
        } catch (SignatureException | InvalidKeyException e) {
            return false;
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Signature verification unavailable", e);
        }
    }

    public static boolean verifyBase64(PublicKey key, byte[] message, String signatureBase64) {
        if (signatureBase64 == null) {
            return false;
        }
        try {
            return verify(key, message, Base64.getDecoder().decode(signatureBase64));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
