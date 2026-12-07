package com.offlineupi.settlement.domain;

public enum EntryDirection {
    DEBIT,
    CREDIT;

    /** Signed effect on an account balance: credits increase it, debits decrease it. */
    public long signed(long amountPaise) {
        return this == CREDIT ? amountPaise : -amountPaise;
    }
}
