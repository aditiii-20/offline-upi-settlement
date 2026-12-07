package com.offlineupi.settlement.domain;

public enum KeyStatus {
    /** Handed to phones and used for new vouchers. */
    ACTIVE,
    /** Rotated out: no longer handed out, still decrypts packets already travelling the mesh. */
    RETIRED,
    /** Compromised or expired: refuses everything. */
    DISABLED
}
