package com.offlineupi.settlement.domain;

public enum VoucherStatus {
    ACTIVE,
    /** Expired and past its settlement grace period; unspent escrow has been refunded. */
    CLOSED
}
