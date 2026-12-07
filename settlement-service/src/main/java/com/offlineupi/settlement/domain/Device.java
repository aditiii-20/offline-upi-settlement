package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A phone, identified by the Ed25519 public key generated inside its hardware keystore. */
@Entity
@Table(name = "devices")
public class Device {

    @Id
    private String id;

    @Column(name = "owner_vpa", nullable = false)
    private String ownerVpa;

    @Column(name = "public_key", nullable = false)
    private String publicKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeviceStatus status;

    /** Timestamp of the last accepted signed request; later requests must be strictly newer (anti-replay). */
    @Column(name = "last_request_ts_ms", nullable = false)
    private long lastRequestTsMs;

    @Column(name = "frozen_reason")
    private String frozenReason;

    @Column(name = "registered_at", nullable = false)
    private Instant registeredAt;

    protected Device() {
    }

    public Device(String id, String ownerVpa, String publicKey, Instant registeredAt) {
        this.id = id;
        this.ownerVpa = ownerVpa;
        this.publicKey = publicKey;
        this.status = DeviceStatus.ACTIVE;
        this.registeredAt = registeredAt;
    }

    public void freeze(String reason) {
        if (status == DeviceStatus.ACTIVE) {
            status = DeviceStatus.FROZEN;
            frozenReason = reason.length() > 300 ? reason.substring(0, 300) : reason;
        }
    }

    public void unfreeze() {
        if (status == DeviceStatus.FROZEN) {
            status = DeviceStatus.ACTIVE;
            frozenReason = null;
        }
    }

    public void acceptRequestTimestamp(long timestampMs) {
        lastRequestTsMs = timestampMs;
    }

    public boolean isActive() {
        return status == DeviceStatus.ACTIVE;
    }

    public String getId() {
        return id;
    }

    public String getOwnerVpa() {
        return ownerVpa;
    }

    public String getPublicKey() {
        return publicKey;
    }

    public DeviceStatus getStatus() {
        return status;
    }

    public long getLastRequestTsMs() {
        return lastRequestTsMs;
    }

    public String getFrozenReason() {
        return frozenReason;
    }
}
