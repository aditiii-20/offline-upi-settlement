package com.offlineupi.common.model;

/** Message on {@code settlement.events}, published through the settlement service's outbox. */
public record SettlementEvent(
        String eventId,
        String paymentId,
        String payerVpa,
        String payeeVpa,
        long amountPaise,
        String status,
        String reason,
        long occurredAtEpochMs) {

    public boolean settled() {
        return "SETTLED".equals(status);
    }
}
