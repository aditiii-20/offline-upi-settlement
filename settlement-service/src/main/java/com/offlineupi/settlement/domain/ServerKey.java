package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * The server's Ed25519 voucher-signing key pair (Base64). There is exactly one row, id 1.
 * A real bank would keep the private half in an HSM or a cloud key vault instead of a table.
 */
@Entity
@Table(name = "server_keys")
public class ServerKey {

    public static final int ID = 1;

    @Id
    private int id;

    @Column(name = "public_key", nullable = false)
    private String publicKey;

    @Column(name = "private_key", nullable = false)
    private String privateKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ServerKey() {
    }

    public ServerKey(String publicKey, String privateKey, Instant createdAt) {
        this.id = ID;
        this.publicKey = publicKey;
        this.privateKey = privateKey;
        this.createdAt = createdAt;
    }

    public String getPublicKey() {
        return publicKey;
    }

    public String getPrivateKey() {
        return privateKey;
    }
}
