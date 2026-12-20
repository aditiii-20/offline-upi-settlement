package com.offlineupi.settlement.support;

import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.PaymentPackets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.time.Clock;
import java.util.UUID;

/** Plays an honest phone (and, when asked, a dishonest one) in tests. */
public final class TestPhone {

    private final String vpa;
    private final String deviceId;
    private final KeyPair keys;
    private final Clock clock;
    private SignedVoucher voucher;
    private long counter;
    private long cumulative;

    public TestPhone(String vpa, String deviceId, KeyPair keys, Clock clock) {
        this.vpa = vpa;
        this.deviceId = deviceId;
        this.keys = keys;
        this.clock = clock;
    }

    public void useVoucher(SignedVoucher voucher) {
        this.voucher = voucher;
        this.cumulative = 0;
    }

    public PaymentInstruction instruction(String payee, long amountPaise) {
        return instructionAt(payee, amountPaise, clock.millis());
    }

    public PaymentInstruction instructionAt(String payee, long amountPaise, long createdAtMs) {
        counter++;
        cumulative += amountPaise;
        return new PaymentInstruction(UUID.randomUUID().toString(), deviceId, vpa, payee, amountPaise, counter,
                cumulative, voucher == null ? null : voucher.voucher().serial(), createdAtMs);
    }

    /** What a modified client would sign: any counter and cumulative it likes. */
    public PaymentInstruction forgedInstruction(String payee, long amountPaise, long counterValue,
                                                long cumulativeValue) {
        return new PaymentInstruction(UUID.randomUUID().toString(), deviceId, vpa, payee, amountPaise, counterValue,
                cumulativeValue, voucher.voucher().serial(), clock.millis());
    }

    public SignedPayment sign(PaymentInstruction instruction) {
        return PaymentPackets.sign(instruction, keys.getPrivate());
    }

    /** Signs a payment exactly as the app would: next counter, running total against the voucher. */
    public SignedPayment pay(String payee, long amountPaise) {
        return sign(instruction(payee, amountPaise));
    }

    public String vpa() {
        return vpa;
    }

    public String deviceId() {
        return deviceId;
    }

    public PrivateKey privateKey() {
        return keys.getPrivate();
    }

    public SignedVoucher voucher() {
        return voucher;
    }
}
