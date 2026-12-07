package com.offlineupi.settlement.domain;

public enum DeviceStatus {
    ACTIVE,
    /** Frozen automatically on proven fraud, or by ops. Its later payments are rejected. */
    FROZEN,
    REVOKED
}
