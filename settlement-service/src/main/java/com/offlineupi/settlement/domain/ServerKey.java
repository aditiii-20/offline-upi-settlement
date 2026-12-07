package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A server key pair. The private half is stored AES-GCM encrypted under the master secret. */
@Entity
@Table(name = "server_keys")
public class ServerKey {

    @Id
    @Column(name = "key_id")
    private String keyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KeyPurpose purpose;

    @Column(name = "public_key", nullable = false)
    private String publicKey;

    @Column(name = "encrypted_private_key", nullable = false)
    private String encryptedPrivateKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KeyStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "retired_at")
    private Instant retiredAt;

    protected ServerKey() {
    }

    public ServerKey(String keyId, KeyPurpose purpose, String publicKey, String encryptedPrivateKey,
                     Instant createdAt) {
        this.keyId = keyId;
        this.purpose = purpose;
        this.publicKey = publicKey;
        this.encryptedPrivateKey = encryptedPrivateKey;
        this.status = KeyStatus.ACTIVE;
        this.createdAt = createdAt;
    }

    public void retire(Instant now) {
        status = KeyStatus.RETIRED;
        retiredAt = now;
    }

    public String getKeyId() {
        return keyId;
    }

    public KeyPurpose getPurpose() {
        return purpose;
    }

    public String getPublicKey() {
        return publicKey;
    }

    public String getEncryptedPrivateKey() {
        return encryptedPrivateKey;
    }

    public KeyStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
