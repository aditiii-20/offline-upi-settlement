package com.offlineupi.common.model;

/** Server-issued offline spending allowance, backed by money locked in the payer's offline escrow. */
public record OfflineVoucher(
        String serial,
        String deviceId,
        String payerVpa,
        long limitPaise,
        long issuedAtEpochMs,
        long expiresAtEpochMs) {
}
