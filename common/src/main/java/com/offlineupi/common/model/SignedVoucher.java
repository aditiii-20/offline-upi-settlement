package com.offlineupi.common.model;

/** A voucher signed with the server's Ed25519 voucher key, verifiable offline by any merchant. */
public record SignedVoucher(OfflineVoucher voucher, String signingKeyId, String signature) {
}
