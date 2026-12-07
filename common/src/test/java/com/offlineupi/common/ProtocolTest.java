package com.offlineupi.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.OfflineVoucher;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.DeviceRequests;
import com.offlineupi.common.protocol.PaymentPackets;
import java.security.KeyPair;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class ProtocolTest {

    private static final KeyPair SERVER = Keys.generateRsa(2048);
    private static final KeyPair DEVICE = Keys.generateEd25519();

    private static PaymentInstruction instruction(long amount) {
        return new PaymentInstruction("pay-1", "dev-1", "alice@upi", "shop@upi", amount, 1, amount, "V1", 1_000L);
    }

    @Test
    void sealedPacketRoundTripsAndSignatureVerifies() {
        SignedPayment signed = PaymentPackets.sign(instruction(500), DEVICE.getPrivate());
        MeshPacket packet = PaymentPackets.seal(signed, "k1", SERVER.getPublic(), 5, 1_000L);

        SignedPayment opened = PaymentPackets.open(packet, SERVER.getPrivate());

        assertThat(opened).isEqualTo(signed);
        assertThat(PaymentPackets.verify(opened, DEVICE.getPublic())).isTrue();
    }

    @Test
    void flippedCiphertextBitIsRejected() {
        MeshPacket packet = PaymentPackets.seal(
                PaymentPackets.sign(instruction(500), DEVICE.getPrivate()), "k1", SERVER.getPublic(), 5, 1_000L);
        byte[] blob = Base64.getDecoder().decode(packet.ciphertext());
        blob[blob.length - 20] ^= 0x01;
        MeshPacket tampered = new MeshPacket(packet.packetId(), "k1", 5, 1_000L,
                Base64.getEncoder().encodeToString(blob));

        assertThatThrownBy(() -> PaymentPackets.open(tampered, SERVER.getPrivate()))
                .isInstanceOf(CryptoException.class);
    }

    @Test
    void relabelledKeyIdIsRejected() {
        MeshPacket packet = PaymentPackets.seal(
                PaymentPackets.sign(instruction(500), DEVICE.getPrivate()), "k1", SERVER.getPublic(), 5, 1_000L);
        MeshPacket relabelled = new MeshPacket(packet.packetId(), "k2", 5, 1_000L, packet.ciphertext());

        assertThatThrownBy(() -> PaymentPackets.open(relabelled, SERVER.getPrivate()))
                .isInstanceOf(CryptoException.class);
    }

    @Test
    void changedAmountBreaksDeviceSignature() {
        SignedPayment signed = PaymentPackets.sign(instruction(500), DEVICE.getPrivate());
        SignedPayment forged = new SignedPayment(instruction(50_000), signed.signature());

        assertThat(PaymentPackets.verify(forged, DEVICE.getPublic())).isFalse();
        assertThat(PaymentPackets.verify(signed, Keys.generateEd25519().getPublic())).isFalse();
        assertThat(PaymentPackets.verify(new SignedPayment(instruction(500), "not-base64!"), DEVICE.getPublic()))
                .isFalse();
    }

    @Test
    void voucherSignatureVerifiesOffline() {
        KeyPair serverVoucherKey = Keys.generateEd25519();
        OfflineVoucher voucher = new OfflineVoucher("V1", "dev-1", "alice@upi", 100_000, 1, 2);
        SignedVoucher signed = DeviceRequests.signVoucher(voucher, "vk1", serverVoucherKey.getPrivate());

        assertThat(DeviceRequests.verifyVoucher(signed, serverVoucherKey.getPublic())).isTrue();
        SignedVoucher inflated = new SignedVoucher(
                new OfflineVoucher("V1", "dev-1", "alice@upi", 9_999_999, 1, 2), "vk1", signed.signature());
        assertThat(DeviceRequests.verifyVoucher(inflated, serverVoucherKey.getPublic())).isFalse();
    }

    @Test
    void publicKeysSurviveBase64RoundTrip() {
        String encoded = Keys.encode(DEVICE.getPublic());
        assertThat(Keys.publicKey(Keys.ED25519, encoded)).isEqualTo(DEVICE.getPublic());
        assertThatThrownBy(() -> Keys.publicKey(Keys.ED25519, "garbage")).isInstanceOf(CryptoException.class);
    }
}
