package com.offlineupi.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.protocol.PaymentPackets;
import com.offlineupi.settlement.domain.DeviceStatus;
import com.offlineupi.settlement.domain.FraudAlert;
import com.offlineupi.settlement.domain.FraudType;
import com.offlineupi.settlement.domain.OfflinePayment;
import com.offlineupi.settlement.domain.PaymentStatus;
import com.offlineupi.settlement.domain.RejectionReason;
import com.offlineupi.settlement.settlement.SettlementResult;
import com.offlineupi.settlement.settlement.SettlementResult.Outcome;
import com.offlineupi.settlement.support.IntegrationTestBase;
import com.offlineupi.settlement.support.TestPhone;
import java.time.Duration;
import java.util.ArrayList;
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
                .extracting(OfflinePayment::getStatus).isEqualTo(PaymentStatus.SETTLED);
    }

    @Test
    void samePaymentUploadedFiftyTimesAtOnceSettlesExactlyOnce() throws Exception {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        SignedPayment payment = alice.pay(shop, 10_000);

        List<SettlementResult> results = runConcurrently(50, i -> settle(payment));

        assertThat(results).filteredOn(r -> r.outcome() == Outcome.SETTLED).hasSize(1);
        assertThat(results).filteredOn(r -> r.outcome() == Outcome.DUPLICATE).hasSize(49);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(10_000);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(40_000);
    }

    @Test
    void hundredDifferentPaymentsHittingOneEscrowAndOneMerchantAtOnceAllSettleWithNoLostUpdates() throws Exception {
        TestPhone alice = phone("alice", 200_000, 150_000);
        String shop = merchant("shop");
        // Signed one after another, as a phone would; then uploaded all at once.
        List<SignedPayment> signed = IntStream.range(0, 100).mapToObj(i -> alice.pay(shop, 1_000)).toList();

        List<SettlementResult> results = runConcurrently(100, i -> settle(signed.get(i)));

        assertThat(results).allMatch(r -> r.outcome() == Outcome.SETTLED);
        assertThat(results).extracting(SettlementResult::paymentId).doesNotHaveDuplicates();
        // Every one of the 100 balance updates on both hot accounts survived: none overwrote another.
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(100_000);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(50_000);
    }

    @Test
    void uploadingTheSamePaymentTwiceIsADuplicateNotASecondPayment() {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        PaymentInstruction instruction = alice.instruction(shop, 5_000);

        SettlementResult first = settle(alice.sign(instruction));
        SettlementResult copy = settle(alice.sign(instruction));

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

        assertThat(settle(mallory.sign(honest)).outcome()).isEqualTo(Outcome.SETTLED);
        SettlementResult second = settle(mallory.sign(cheat));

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
            List<SignedPayment> signed = List.of(mallory.sign(toA), mallory.sign(toB));

            List<SettlementResult> results = runConcurrently(2, i -> settle(signed.get(i)));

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
        SettlementResult lie = settle(mallory.sign(mallory.forgedInstruction(shop, 10_000, 99, 10_000)));

        assertThat(lie.reason()).isEqualTo(RejectionReason.OVERSPEND);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(15_000);
    }

    @Test
    void tamperedForgedAndUnknownDevicePaymentsMoveNoMoney() {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");

        // Someone along the way changes the amount after Alice signed it.
        SignedPayment genuine = alice.pay(shop, 5_000);
        PaymentInstruction i = genuine.instruction();
        SignedPayment tampered = new SignedPayment(new PaymentInstruction(i.paymentId(), i.deviceId(), i.payerVpa(),
                i.payeeVpa(), 50_000, i.counter(), 50_000, i.voucherSerial(), i.createdAtEpochMs()),
                genuine.signature());
        assertThat(settle(tampered).reason()).isEqualTo(RejectionReason.BAD_SIGNATURE);

        // Someone signs a payment from Alice's device with their own key.
        SignedPayment forged = PaymentPackets.sign(alice.instruction(shop, 5_000), Keys.generateEd25519().getPrivate());
        assertThat(settle(forged).reason()).isEqualTo(RejectionReason.BAD_SIGNATURE);

        PaymentInstruction ghost = new PaymentInstruction("pay-ghost", "no-such-device", alice.vpa(), shop, 1_000,
                1, 1_000, null, clock.millis());
        assertThat(settle(PaymentPackets.sign(ghost, Keys.generateEd25519().getPrivate())).reason())
                .isEqualTo(RejectionReason.UNKNOWN_DEVICE);

        assertThat(balances(shop).mainBalancePaise()).isZero();
        // A forger must not be able to lock the real owner out.
        assertThat(deviceRepository.findById(alice.deviceId())).get()
                .extracting(d -> d.getStatus()).isEqualTo(DeviceStatus.ACTIVE);
        assertThat(settle(genuine).outcome()).isEqualTo(Outcome.SETTLED);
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
        assertThat(settle(alice.sign(signedBeforeExpiry)).reason()).isEqualTo(RejectionReason.VOUCHER_CLOSED);
        assertThat(balances(shop).mainBalancePaise()).isEqualTo(10_000);
    }

    @Test
    void oldAndFutureDatedPaymentsAreRejected() {
        TestPhone alice = phone("alice", 100_000, 40_000);
        String shop = merchant("shop");

        long eightDaysAgo = clock.millis() - Duration.ofDays(8).toMillis();
        long tomorrow = clock.millis() + Duration.ofDays(1).toMillis();

        assertThat(settle(alice.sign(alice.instructionAt(shop, 1_000, eightDaysAgo))).reason())
                .isEqualTo(RejectionReason.STALE);
        assertThat(settle(alice.sign(alice.instructionAt(shop, 1_000, tomorrow))).reason())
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
