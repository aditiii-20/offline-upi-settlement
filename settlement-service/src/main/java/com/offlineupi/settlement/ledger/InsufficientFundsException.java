package com.offlineupi.settlement.ledger;

import com.offlineupi.settlement.domain.AccountKind;

public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(String vpa, AccountKind kind, long requestedPaise, long availablePaise) {
        super("Insufficient funds in " + kind + " of " + vpa + ": needs " + requestedPaise + " paise, has "
                + availablePaise);
    }
}
