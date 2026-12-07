package com.offlineupi.settlement.domain;

import com.offlineupi.common.model.PaymentInstruction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Outcome of an attributable (correctly signed) offline payment, settled or rejected. */
@Entity
@Table(name = "offline_payments")
public class OfflinePayment {

    @Id
    @Column(name = "payment_id")
    private String paymentId;

    @Column(name = "device_id", nullable = false)
    private String deviceId;

    @Column(nullable = false)
    private long counter;

    @Column(name = "payer_vpa", nullable = false)
    private String payerVpa;

    @Column(name = "payee_vpa", nullable = false)
    private String payeeVpa;

    @Column(name = "amount_paise", nullable = false)
    private long amountPaise;

    @Column(name = "voucher_serial")
    private String voucherSerial;

    @Column(name = "instruction_hash", nullable = false)
    private String instructionHash;

    @Column(name = "packet_hash", nullable = false)
    private String packetHash;

    @Column(name = "bridge_id")
    private String bridgeId;

    @Column(name = "hop_count", nullable = false)
    private int hopCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Enumerated(EnumType.STRING)
    private RejectionReason reason;

    @Column(name = "signed_at", nullable = false)
    private Instant signedAt;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected OfflinePayment() {
    }

    public OfflinePayment(PaymentInstruction instruction, String instructionHash, String packetHash, String bridgeId,
                          int hopCount, PaymentStatus status, RejectionReason reason, Instant processedAt) {
        this.paymentId = instruction.paymentId();
        this.deviceId = instruction.deviceId();
        this.counter = instruction.counter();
        this.payerVpa = instruction.payerVpa();
        this.payeeVpa = instruction.payeeVpa();
        this.amountPaise = instruction.amountPaise();
        this.voucherSerial = instruction.voucherSerial();
        this.instructionHash = instructionHash;
        this.packetHash = packetHash;
        this.bridgeId = bridgeId;
        this.hopCount = hopCount;
        this.status = status;
        this.reason = reason;
        this.signedAt = Instant.ofEpochMilli(instruction.createdAtEpochMs());
        this.processedAt = processedAt;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public long getCounter() {
        return counter;
    }

    public String getPayerVpa() {
        return payerVpa;
    }

    public String getPayeeVpa() {
        return payeeVpa;
    }

    public long getAmountPaise() {
        return amountPaise;
    }

    public String getVoucherSerial() {
        return voucherSerial;
    }

    public String getInstructionHash() {
        return instructionHash;
    }

    public String getBridgeId() {
        return bridgeId;
    }

    public int getHopCount() {
        return hopCount;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public RejectionReason getReason() {
        return reason;
    }

    public Instant getSignedAt() {
        return signedAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
