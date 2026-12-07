package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Idempotency record keyed by packet hash. Inserted with persist, so a racing duplicate fails on the key. */
@Entity
@Table(name = "processed_packets")
public class ProcessedPacket {

    @Id
    @Column(name = "packet_hash")
    private String packetHash;

    @Column(name = "payment_id")
    private String paymentId;

    @Column(nullable = false)
    private String outcome;

    @Enumerated(EnumType.STRING)
    private RejectionReason reason;

    @Column(name = "bridge_id")
    private String bridgeId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected ProcessedPacket() {
    }

    public ProcessedPacket(String packetHash, String paymentId, String outcome, RejectionReason reason,
                           String bridgeId, Instant processedAt) {
        this.packetHash = packetHash;
        this.paymentId = paymentId;
        this.outcome = outcome;
        this.reason = reason;
        this.bridgeId = bridgeId;
        this.processedAt = processedAt;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public RejectionReason getReason() {
        return reason;
    }
}
