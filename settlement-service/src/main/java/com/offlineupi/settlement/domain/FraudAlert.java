package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "fraud_alerts")
public class FraudAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_id", nullable = false)
    private String deviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FraudType type;

    @Column(name = "payment_id")
    private String paymentId;

    @Column(nullable = false)
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected FraudAlert() {
    }

    public FraudAlert(String deviceId, FraudType type, String paymentId, String details, Instant createdAt) {
        this.deviceId = deviceId;
        this.type = type;
        this.paymentId = paymentId;
        this.details = details.length() > 1000 ? details.substring(0, 1000) : details;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public FraudType getType() {
        return type;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public String getDetails() {
        return details;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
