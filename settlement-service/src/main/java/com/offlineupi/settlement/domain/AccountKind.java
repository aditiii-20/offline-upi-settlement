package com.offlineupi.settlement.domain;

public enum AccountKind {
    /** Spendable online balance. */
    MAIN,
    /** Money locked for offline spending, backing issued vouchers. */
    OFFLINE_ESCROW,
    /** Mirror of money outside the system (the bank). The only kind allowed to go negative. */
    SYSTEM;

    public boolean mayGoNegative() {
        return this == SYSTEM;
    }
}
