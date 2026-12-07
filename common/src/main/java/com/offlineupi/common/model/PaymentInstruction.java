package com.offlineupi.common.model;

/**
 * What the payer's phone signs. Every field is covered by the device signature.
 *
 * @param counter              strictly unique per device; reuse is proof of a double-spend
 * @param cumulativeSpentPaise total the device has spent against {@code voucherSerial}, including this payment
 */
public record PaymentInstruction(
        String paymentId,
        String deviceId,
        String payerVpa,
        String payeeVpa,
        long amountPaise,
        long counter,
        long cumulativeSpentPaise,
        String voucherSerial,
        long createdAtEpochMs) {
}
