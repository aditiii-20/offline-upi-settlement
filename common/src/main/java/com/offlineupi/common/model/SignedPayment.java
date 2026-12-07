package com.offlineupi.common.model;

/** A payment instruction plus the device's Base64 Ed25519 signature over its canonical JSON. */
public record SignedPayment(PaymentInstruction instruction, String signature) {
}
