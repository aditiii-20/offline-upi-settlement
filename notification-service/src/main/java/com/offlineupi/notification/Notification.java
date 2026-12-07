package com.offlineupi.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false)
    private String eventId;

    @Column(name = "recipient_vpa", nullable = false)
    private String recipientVpa;

    @Column(name = "payment_id", nullable = false)
    private String paymentId;

    @Column(nullable = false)
    private String kind;

    @Column(name = "amount_paise", nullable = false)
    private long amountPaise;

    @Column(nullable = false)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Notification() {
    }

    public Notification(String eventId, String recipientVpa, String paymentId, String kind, long amountPaise,
                        String message, Instant createdAt) {
        this.eventId = eventId;
        this.recipientVpa = recipientVpa;
        this.paymentId = paymentId;
        this.kind = kind;
        this.amountPaise = amountPaise;
        this.message = message;
        this.createdAt = createdAt;
    }

    public String getEventId() {
        return eventId;
    }

    public String getRecipientVpa() {
        return recipientVpa;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public String getKind() {
        return kind;
    }

    public long getAmountPaise() {
        return amountPaise;
    }

    public String getMessage() {
        return message;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
