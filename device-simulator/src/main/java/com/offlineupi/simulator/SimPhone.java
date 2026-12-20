package com.offlineupi.simulator;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.PaymentPackets;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A phone. As a payer it holds its Ed25519 key (on Android, inside the Keystore), its voucher and a counter.
 * As a merchant it stores the signed payments it received offline (by QR code or Bluetooth) until it can sync.
 */
final class SimPhone {

    private final String name;
    private final String vpa;
    private final KeyPair keys = Keys.generateEd25519();
    private final List<SignedPayment> received = new ArrayList<>();
    private String deviceId;
    private SignedVoucher voucher;
    private long counter;
    private long cumulative;

    SimPhone(String name, String vpa) {
        this.name = name;
        this.vpa = vpa;
    }

    void register(ApiClient api) {
        deviceId = api.registerDevice(vpa, keys.getPublic());
    }

    void loadVoucher(ApiClient api, long amountPaise) {
        voucher = api.loadVoucher(deviceId, keys.getPrivate(), amountPaise);
        cumulative = 0;
    }

    /** What an honest app does for each payment: next counter, running total against the voucher. */
    PaymentInstruction nextInstruction(String payeeVpa, long amountPaise) {
        counter++;
        cumulative += amountPaise;
        return new PaymentInstruction(UUID.randomUUID().toString(), deviceId, vpa, payeeVpa, amountPaise, counter,
                cumulative, voucher.voucher().serial(), System.currentTimeMillis());
    }

    SignedPayment sign(PaymentInstruction instruction) {
        return PaymentPackets.sign(instruction, keys.getPrivate());
    }

    void receive(SignedPayment payment) {
        received.add(payment);
    }

    List<SignedPayment> received() {
        return List.copyOf(received);
    }

    String name() {
        return name;
    }

    String vpa() {
        return vpa;
    }

    String deviceId() {
        return deviceId;
    }

    SignedVoucher voucher() {
        return voucher;
    }
}
