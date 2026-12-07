package com.offlineupi.settlement.settlement;

import com.offlineupi.settlement.domain.RejectionReason;

public record SettlementResult(Outcome outcome, String paymentId, RejectionReason reason) {

    public enum Outcome {
        SETTLED,
        REJECTED,
        DUPLICATE
    }

    static SettlementResult settled(String paymentId) {
        return new SettlementResult(Outcome.SETTLED, paymentId, null);
    }

    static SettlementResult rejected(String paymentId, RejectionReason reason) {
        return new SettlementResult(Outcome.REJECTED, paymentId, reason);
    }

    static SettlementResult duplicate(String paymentId) {
        return new SettlementResult(Outcome.DUPLICATE, paymentId, null);
    }
}
