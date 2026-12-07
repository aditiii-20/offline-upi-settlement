package com.offlineupi.settlement.domain;

public enum FraudType {
    /** The device signed two different payments with the same counter or payment id. */
    DOUBLE_SPEND,
    /** The device signed payments beyond its voucher limit. */
    OVERSPEND,
    /** Someone presented a payment for this device that its key did not sign. */
    BAD_SIGNATURE
}
