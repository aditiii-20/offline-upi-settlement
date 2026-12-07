package com.offlineupi.settlement.keys;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Hashing;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts server private keys at rest with AES-256-GCM under a key derived from the master secret.
 * In production the master secret would live in a KMS or Vault; here it comes from configuration.
 */
public final class SecretBox {

    private static final int IV_LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public SecretBox(String masterSecret) {
        if (masterSecret == null || masterSecret.length() < 16) {
            throw new IllegalArgumentException("offlineupi.keys.master-secret must be at least 16 characters");
        }
        this.key = new SecretKeySpec(Hashing.sha256(masterSecret.getBytes(StandardCharsets.UTF_8)), "AES");
    }

    public String seal(byte[] plaintext) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);
            return Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(IV_LENGTH + ciphertext.length).put(iv).put(ciphertext).array());
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Cannot seal secret", e);
        }
    }

    public byte[] open(String sealed) {
        try {
            byte[] blob = Base64.getDecoder().decode(sealed);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, blob, 0, IV_LENGTH));
            return cipher.doFinal(Arrays.copyOfRange(blob, IV_LENGTH, blob.length));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new CryptoException("Cannot open secret (wrong master secret?)", e);
        }
    }
}
