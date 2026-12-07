package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Server-side record of an offline spending allowance. Its limit is fully backed by escrow. */
@Entity
@Table(name = "vouchers")
public class Voucher {

    @Id
    private String serial;

    @Column(name = "device_id", nullable = false)
    private String deviceId;

    @Column(name = "payer_vpa", nullable = false)
    private String payerVpa;

    @Column(name = "limit_paise", nullable = false)
    private long limitPaise;

    @Column(name = "settled_paise", nullable = false)
    private long settledPaise;

    @Column(name = "refunded_paise", nullable = false)
    private long refundedPaise;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VoucherStatus status;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected Voucher() {
    }

    public Voucher(String serial, String deviceId, String payerVpa, long limitPaise, Instant issuedAt,
                   Instant expiresAt) {
        this.serial = serial;
        this.deviceId = deviceId;
        this.payerVpa = payerVpa;
        this.limitPaise = limitPaise;
        this.status = VoucherStatus.ACTIVE;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
    }

    public long remainingPaise() {
        return limitPaise - settledPaise;
    }

    public void recordSettlement(long amountPaise) {
        if (amountPaise > remainingPaise()) {
            throw new IllegalStateException("Voucher " + serial + " would be overspent");
        }
        settledPaise += amountPaise;
    }

    public void close(long refundedPaise, Instant now) {
        this.refundedPaise = refundedPaise;
        this.status = VoucherStatus.CLOSED;
        this.closedAt = now;
    }

    public String getSerial() {
        return serial;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public String getPayerVpa() {
        return payerVpa;
    }

    public long getLimitPaise() {
        return limitPaise;
    }

    public long getSettledPaise() {
        return settledPaise;
    }

    public long getRefundedPaise() {
        return refundedPaise;
    }

    public VoucherStatus getStatus() {
        return status;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
