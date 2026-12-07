package com.offlineupi.common.model;

/**
 * What travels phone to phone. Relays can read only these outer fields; {@code ciphertext} is a
 * {@link com.offlineupi.common.crypto.HybridCrypto} blob (Base64) of a {@link SignedPayment}.
 */
public record MeshPacket(String packetId, String keyId, int ttl, long createdAtEpochMs, String ciphertext) {

    public MeshPacket withTtl(int newTtl) {
        return new MeshPacket(packetId, keyId, newTtl, createdAtEpochMs, ciphertext);
    }
}
