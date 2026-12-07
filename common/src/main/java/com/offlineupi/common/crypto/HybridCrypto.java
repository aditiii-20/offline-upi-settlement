package com.offlineupi.common.crypto;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/**
 * Hybrid public-key encryption: a fresh AES-256-GCM key per message, wrapped with RSA-OAEP (SHA-256).
 *
 * <pre>
 * blob = [u16 wrappedKeyLength][wrappedKey][12-byte IV][ciphertext || 16-byte GCM tag]
 * </pre>
 *
 * The caller's associated data (the server key id) is authenticated but not encrypted, so a packet
 * cannot be relabelled with a different key id.
 */
public final class HybridCrypto {

    private static final String RSA_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final OAEPParameterSpec OAEP =
            new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
    private static final String AES_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_WRAPPED_KEY_LENGTH = 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private HybridCrypto() {
    }

    public static byte[] encrypt(PublicKey rsaKey, byte[] plaintext, byte[] associatedData) {
        try {
            KeyGenerator keyGenerator = KeyGenerator.getInstance("AES");
            keyGenerator.init(256);
            SecretKey aesKey = keyGenerator.generateKey();

            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher aes = Cipher.getInstance(AES_TRANSFORMATION);
            aes.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
            aes.updateAAD(associatedData);
            byte[] ciphertext = aes.doFinal(plaintext);

            Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
            rsa.init(Cipher.ENCRYPT_MODE, rsaKey, OAEP);
            byte[] wrappedKey = rsa.doFinal(aesKey.getEncoded());

            return ByteBuffer.allocate(2 + wrappedKey.length + IV_LENGTH + ciphertext.length)
                    .putShort((short) wrappedKey.length)
                    .put(wrappedKey)
                    .put(iv)
                    .put(ciphertext)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Encryption failed", e);
        }
    }

    public static byte[] decrypt(PrivateKey rsaKey, byte[] blob, byte[] associatedData) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(blob);
            int wrappedLength = Short.toUnsignedInt(buffer.getShort());
            if (wrappedLength == 0 || wrappedLength > MAX_WRAPPED_KEY_LENGTH
                    || buffer.remaining() < wrappedLength + IV_LENGTH + TAG_BITS / 8) {
                throw new CryptoException("Malformed ciphertext");
            }
            byte[] wrappedKey = new byte[wrappedLength];
            buffer.get(wrappedKey);
            byte[] iv = new byte[IV_LENGTH];
            buffer.get(iv);
            byte[] ciphertext = new byte[buffer.remaining()];
            buffer.get(ciphertext);

            Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
            rsa.init(Cipher.DECRYPT_MODE, rsaKey, OAEP);
            byte[] aesKey = rsa.doFinal(wrappedKey);

            Cipher aes = Cipher.getInstance(AES_TRANSFORMATION);
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            aes.updateAAD(associatedData);
            return aes.doFinal(ciphertext);
        } catch (GeneralSecurityException | BufferUnderflowException e) {
            throw new CryptoException("Decryption failed", e);
        }
    }
}
