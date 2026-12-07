package com.offlineupi.settlement.domain;

import com.offlineupi.common.crypto.Keys;

public enum KeyPurpose {
    /** RSA key phones encrypt mesh packets to. */
    PACKET_ENCRYPTION(Keys.RSA, "pk"),
    /** Ed25519 key that signs offline vouchers. */
    VOUCHER_SIGNING(Keys.ED25519, "vk");

    private final String algorithm;
    private final String idPrefix;

    KeyPurpose(String algorithm, String idPrefix) {
        this.algorithm = algorithm;
        this.idPrefix = idPrefix;
    }

    public String algorithm() {
        return algorithm;
    }

    public String idPrefix() {
        return idPrefix;
    }
}
