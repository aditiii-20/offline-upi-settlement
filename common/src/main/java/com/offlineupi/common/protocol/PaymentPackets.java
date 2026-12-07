package com.offlineupi.common.protocol;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Hashing;
import com.offlineupi.common.crypto.HybridCrypto;
import com.offlineupi.common.crypto.Signatures;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;
import java.util.UUID;

/** Builds and opens mesh packets. Used by phones (simulator) and the settlement service alike. */
public final class PaymentPackets {

    private static final String AAD_PREFIX = "offlineupi/v1|";

    private PaymentPackets() {
    }

    public static SignedPayment sign(PaymentInstruction instruction, PrivateKey deviceKey) {
        return new SignedPayment(instruction, Signatures.signBase64(deviceKey, Json.canonicalBytes(instruction)));
    }

    public static boolean verify(SignedPayment payment, PublicKey deviceKey) {
        return payment.instruction() != null
                && Signatures.verifyBase64(deviceKey, Json.canonicalBytes(payment.instruction()), payment.signature());
    }

    public static MeshPacket seal(SignedPayment payment, String keyId, PublicKey serverKey, int ttl, long nowEpochMs) {
        byte[] blob = HybridCrypto.encrypt(serverKey, Json.canonicalBytes(payment), associatedData(keyId));
        return new MeshPacket(UUID.randomUUID().toString(), keyId, ttl, nowEpochMs,
                Base64.getEncoder().encodeToString(blob));
    }

    /**
     * Decrypts and parses a packet.
     *
     * @throws CryptoException if the ciphertext is malformed, tampered with or sealed for another key
     * @throws com.offlineupi.common.json.JsonException if the plaintext is not a signed payment
     */
    public static SignedPayment open(MeshPacket packet, PrivateKey serverKey) {
        byte[] plaintext = HybridCrypto.decrypt(serverKey, ciphertextBytes(packet), associatedData(packet.keyId()));
        return Json.read(plaintext, SignedPayment.class);
    }

    /** Identity of a packet for de-duplication: SHA-256 of its ciphertext. */
    public static String packetHash(MeshPacket packet) {
        return Hashing.sha256Hex(ciphertextBytes(packet));
    }

    public static byte[] ciphertextBytes(MeshPacket packet) {
        if (packet.ciphertext() == null) {
            throw new CryptoException("Missing ciphertext");
        }
        try {
            return Base64.getDecoder().decode(packet.ciphertext());
        } catch (IllegalArgumentException e) {
            throw new CryptoException("Ciphertext is not Base64", e);
        }
    }

    /** Hash of the signed payload, used to tell a harmless re-sealed copy from a conflicting payment. */
    public static String instructionHash(PaymentInstruction instruction) {
        return Hashing.sha256Hex(Json.canonicalBytes(instruction));
    }

    private static byte[] associatedData(String keyId) {
        return (AAD_PREFIX + keyId).getBytes(StandardCharsets.UTF_8);
    }
}
