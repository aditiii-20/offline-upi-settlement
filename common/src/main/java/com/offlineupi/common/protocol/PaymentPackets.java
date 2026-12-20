package com.offlineupi.common.protocol;

import com.offlineupi.common.crypto.Hashing;
import com.offlineupi.common.crypto.Signatures;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import java.security.PrivateKey;
import java.security.PublicKey;

/** Signs and checks offline payments. Used by phones (simulator) and the settlement service alike. */
public final class PaymentPackets {

    private PaymentPackets() {
    }

    /** The payer's phone signs the canonical JSON of the instruction with its Ed25519 device key. */
    public static SignedPayment sign(PaymentInstruction instruction, PrivateKey deviceKey) {
        return new SignedPayment(instruction, Signatures.signBase64(deviceKey, Json.canonicalBytes(instruction)));
    }

    /** False if any field was changed after signing, or if another device signed it. */
    public static boolean verify(SignedPayment payment, PublicKey deviceKey) {
        return payment != null
                && payment.instruction() != null
                && Signatures.verifyBase64(deviceKey, Json.canonicalBytes(payment.instruction()), payment.signature());
    }

    /** Hash of the signed content, used to tell a harmless second upload from a conflicting payment. */
    public static String instructionHash(PaymentInstruction instruction) {
        return Hashing.sha256Hex(Json.canonicalBytes(instruction));
    }
}
