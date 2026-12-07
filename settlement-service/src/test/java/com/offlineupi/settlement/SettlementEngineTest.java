package com.offlineupi.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.protocol.PaymentPackets;
import com.offlineupi.settlement.domain.DeviceStatus;
import com.offlineupi.settlement.domain.FraudAlert;
import com.offlineupi.settlement.domain.FraudType;
import com.offlineupi.settlement.domain.KeyPurpose;
import com.offlineupi.settlement.domain.OfflinePayment;
import com.offlineupi.settlement.domain.PaymentStatus;
import com.offlineupi.settlement.domain.RejectionReason;
import com.offlineupi.settlement.settlement.SettlementResult;
import com.offlineupi.settlement.settlement.SettlementResult.Outcome;
import com.offlineupi.settlement.support.IntegrationTestBase;
import com.offlineupi.settlement.support.TestPhone;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SettlementEngineTest extends IntegrationTestBase {

    @Test
    void offlinePaymentMovesMoneyFromPayerEscrowToPayee() {
        TestPhone alice = phone("alice", 500_000, 100_000);
        String shop = merchant("shop");
        assertThat(balances(alice.vpa()).mainBalancePaise()).isEqualTo(400_000);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(100_000);

        SettlementResult first = settle(alice.pay(shop, 15_000));
        SettlementResult second = settle(alice.pay(shop, 20_000));

        assertThat(first.outcome()).isEqualTo(Outcome.SETTLED);
        assertThat(second.outcome()).isEqualTo(Outcome.SETTLED);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(65_000);
        assertThat(balances(alice.vpa()).mainBalancePaise()).isEqualTo(400_000);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(35_000);
        assertThat(payments.findById(first.paymentId())).get()
                .extracting(OfflinePayment::getStatus, OfflinePayment::getBridgeId)
                .containsExactly(PaymentStatus.SETTLED, "bridge-test");
    }

    @Test
    void samePacketArrivingFromFiftyBridgesAtOnceSettlesExactlyOnce() throws Exception {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        MeshPacket packet = alice.pay(shop, 10_000);

        List<SettlementResult> results = runConcurrently(50,
                i -> settlement.settle(viaBridge(packet, "bridge-" + i)));

        assertThat(results).filteredOn(r -> r.outcome() == Outcome.SETTLED).hasSize(1);
        assertThat(results).filteredOn(r -> r.outcome() == Outcome.DUPLICATE).hasSize(49);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(10_000);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(40_000);
    }

    @Test
    void resealedCopyOfTheSamePaymentIsADuplicateNotASecondPayment() {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        PaymentInstruction instruction = alice.instruction(shop, 5_000);

        SettlementResult first = settle(alice.seal(instruction));
        SettlementResult copy = settle(alice.seal(instruction));

        assertThat(first.outcome()).isEqualTo(Outcome.SETTLED);
        assertThat(copy.outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(copy.paymentId()).isEqualTo(first.paymentId());
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(5_000);
    }

    @Test
    void reusingACounterIsCaughtAsDoubleSpendAndFreezesTheDevice() {
        TestPhone mallory = phone("mallory", 100_000, 50_000);
        String shopA = merchant("shop-a");
        String shopB = merchant("shop-b");
        PaymentInstruction honest = mallory.instruction(shopA, 30_000);
        PaymentInstruction cheat = mallory.forgedInstruction(shopB, 30_000, honest.counter(),
                honest.cumulativeSpentPaise());

        assertThat(settle(mallory.seal(honest)).outcome()).isEqualTo(Outcome.SETTLED);
        SettlementResult second = settle(mallory.seal(cheat));

        assertThat(second.outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(second.reason()).isEqualTo(RejectionReason.DOUBLE_SPEND);
        assertThat(balances(shopB).mainBalancePaise()).isZero();
        assertThat(deviceRepository.findById(mallory.deviceId())).get()
                .extracting(d -> d.getStatus()).isEqualTo(DeviceStatus.FROZEN);
        assertThat(fraudAlerts.findByDeviceIdOrderByIdDesc(mallory.deviceId()))
                .extracting(FraudAlert::getType).contains(FraudType.DOUBLE_SPEND);
        assertThat(payments.findById(cheat.paymentId())).get()
                .extracting(OfflinePayment::getReason).isEqualTo(RejectionReason.DOUBLE_SPEND);

        SettlementResult afterFreeze = settle(mallory.pay(shopA, 1_000));
        assertThat(afterFreeze.reason()).isEqualTo(RejectionReason.DEVICE_BLOCKED);
    }

    @Test
    void twoPaymentsRacingOnTheSameCounterSettleExactlyOne() throws Exception {
        for (int round = 0; round < 5; round++) {
            TestPhone mallory = phone("mallory", 100_000, 50_000);
            String shopA = merchant("shop-a");
            String shopB = merchant("shop-b");
            PaymentInstruction toA = mallory.instruction(shopA, 30_000);
            PaymentInstruction toB = mallory.forgedInstruction(shopB, 30_000, toA.counter(),
                    toA.cumulativeSpentPaise());
            List<MeshPacket> packets = List.of(mallory.seal(toA), mallory.seal(toB));

            List<SettlementResult> results = runConcurrently(2, i -> settle(packets.get(i)));

            assertThat(results).filteredOn(r -> r.outcome() == Outcome.SETTLED).hasSize(1);
            assertThat(results).filteredOn(r -> r.reason() == RejectionReason.DOUBLE_SPEND).hasSize(1);
            assertThat(balances(shopA).mainBalancePaise() + balances(shopB).mainBalancePaise()).isEqualTo(30_000);
        }
    }

    @Test
    void spendingBeyondTheVoucherIsRejectedAsOverspend() {
        TestPhone mallory = phone("mallory", 100_000, 20_000);
        String shop = merchant("shop");

        assertThat(settle(mallory.pay(shop, 15_000)).outcome()).isEqualTo(Outcome.SETTLED);
        SettlementResult over = settle(mallory.pay(shop, 10_000));

        assertThat(over.reason()).isEqualTo(RejectionReason.OVERSPEND);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(15_000);
        assertThat(deviceRepository.findById(mallory.deviceId())).get()
                .extracting(d -> d.getStatus()).isEqualTo(DeviceStatus.FROZEN);
    }

    @Test
    void lyingAboutCumulativeSpendDoesNotBeatTheVoucherLimit() {
        TestPhone mallory = phone("mallory", 100_000, 20_000);
        String shop = merchant("shop");

        assertThat(settle(mallory.pay(shop, 15_000)).outcome()).isEqualTo(Outcome.SETTLED);
        // Claims a cumulative of 10,000 although 15,000 was already spent.
        SettlementResult lie = settle(mallory.seal(mallory.forgedInstruction(shop, 10_000, 99, 10_000)));

        assertThat(lie.reason()).isEqualTo(RejectionReason.OVERSPEND);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(15_000);
    }

    @Test
    void tamperedUnknownKeyAndForgedPacketsMoveNoMoney() {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");

        MeshPacket genuine = alice.pay(shop, 5_000);
        byte[] blob = Base64.getDecoder().decode(genuine.ciphertext());
        blob[blob.length - 5] ^= 0x01;
        MeshPacket tampered = new MeshPacket(genuine.packetId(), genuine.keyId(), 5, genuine.createdAtEpochMs(),
                Base64.getEncoder().encodeToString(blob));
        assertThat(settle(tampered).reason()).isEqualTo(RejectionReason.TAMPERED);

        MeshPacket unknownKey = new MeshPacket("p", "pk-does-not-exist", 5, 0, genuine.ciphertext());
        assertThat(settle(unknownKey).reason()).isEqualTo(RejectionReason.UNKNOWN_KEY);

        PaymentInstruction claimed = alice.instruction(shop, 5_000);
        MeshPacket forged = PaymentPackets.seal(
                PaymentPackets.sign(claimed, Keys.generateEd25519().getPrivate()),
                alice.server().keyId(), alice.server().publicKey(), 5, clock.millis());
        SettlementResult forgedResult = settle(forged);
        assertThat(forgedResult.reason()).isEqualTo(RejectionReason.BAD_SIGNATURE);

        assertThat(balances(shop).mainBalancePaise()).isZero();
        // A forger must not be able to lock the real owner out.
        assertThat(deviceRepository.findById(alice.deviceId())).get()
                .extracting(d -> d.getStatus()).isEqualTo(DeviceStatus.ACTIVE);
        assertThat(settle(alice.pay(shop, 5_000)).outcome()).isEqualTo(Outcome.SETTLED);
    }

    @Test
    void packetsSealedWithARetiredKeyStillSettleAfterRotation() {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        MeshPacket inFlight = alice.pay(shop, 7_500);

        String newKeyId = keys.rotate(KeyPurpose.PACKET_ENCRYPTION).getKeyId();

        assertThat(newKeyId).isNotEqualTo(inFlight.keyId());
        assertThat(settle(inFlight).outcome()).isEqualTo(Outcome.SETTLED);
        assertThat(settle(alice.sealWith(alice.instruction(shop, 2_500), serverPacketKey())).outcome())
                .isEqualTo(Outcome.SETTLED);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(10_000);
    }

    @Test
    void expiredVoucherIsRefundedAndLatePaymentsAgainstItAreRejected() {
        TestPhone alice = phone("alice", 100_000, 40_000);
        String shop = merchant("shop");
        assertThat(settle(alice.pay(shop, 10_000)).outcome()).isEqualTo(Outcome.SETTLED);
        PaymentInstruction signedBeforeExpiry = alice.instruction(shop, 5_000);

        clock.advance(Duration.ofHours(72 + 72 + 1));
        vouchers.closeExpiredVouchers();

        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isZero();
        assertThat(balances(alice.vpa()).mainBalancePaise()).isEqualTo(90_000);
        assertThat(settle(alice.seal(signedBeforeExpiry)).reason()).isEqualTo(RejectionReason.VOUCHER_CLOSED);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(10_000);
    }

    @Test
    void oldAndFutureDatedPacketsAreRejected() {
        TestPhone alice = phone("alice", 100_000, 40_000);
        String shop = merchant("shop");

        long eightDaysAgo = clock.millis() - Duration.ofDays(8).toMillis();
        long tomorrow = clock.millis() + Duration.ofDays(1).toMillis();

        assertThat(settle(alice.seal(alice.instructionAt(shop, 1_000, eightDaysAgo))).reason())
                .isEqualTo(RejectionReason.STALE);
        assertThat(settle(alice.seal(alice.instructionAt(shop, 1_000, tomorrow))).reason())
                .isEqualTo(RejectionReason.FUTURE_DATED);
    }

    @Test
    void paymentToAnUnknownPayeeIsRejectedAndEscrowIsUntouched() {
        TestPhone alice = phone("alice", 100_000, 40_000);

        SettlementResult result = settle(alice.pay("nobody@upi", 1_000));

        assertThat(result.reason()).isEqualTo(RejectionReason.UNKNOWN_PAYEE);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(40_000);
    }

    @FunctionalInterface
    interface IndexedTask {
        SettlementResult run(int index) throws Exception;
    }

    private static List<SettlementResult> runConcurrently(int tasks, IndexedTask task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(tasks, 16));
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<SettlementResult>> futures = IntStream.range(0, tasks)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return task.run(i);
                    }))
                    .toList();
            start.countDown();
            List<SettlementResult> results = new ArrayList<>();
            for (Future<SettlementResult> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
