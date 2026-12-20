package com.offlineupi.settlement.settlement;

import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.protocol.PaymentPackets;
import com.offlineupi.settlement.config.OfflineUpiProperties;
import com.offlineupi.settlement.device.DeviceService;
import com.offlineupi.settlement.domain.AccountKind;
import com.offlineupi.settlement.domain.AccountRepository;
import com.offlineupi.settlement.domain.Device;
import com.offlineupi.settlement.domain.DeviceCounter;
import com.offlineupi.settlement.domain.DeviceCounterRepository;
import com.offlineupi.settlement.domain.DeviceRepository;
import com.offlineupi.settlement.domain.FraudAlert;
import com.offlineupi.settlement.domain.FraudType;
import com.offlineupi.settlement.domain.OfflinePayment;
import com.offlineupi.settlement.domain.OfflinePaymentRepository;
import com.offlineupi.settlement.domain.PaymentStatus;
import com.offlineupi.settlement.domain.RejectionReason;
import com.offlineupi.settlement.domain.TxnType;
import com.offlineupi.settlement.domain.Voucher;
import com.offlineupi.settlement.domain.VoucherStatus;
import com.offlineupi.settlement.ledger.InsufficientFundsException;
import com.offlineupi.settlement.ledger.LedgerService;
import com.offlineupi.settlement.ledger.LedgerService.Leg;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Settles one offline payment exactly once. See docs/ARCHITECTURE.md for the list of checks.
 *
 * <p>Everything for one payment happens in one database transaction: fraud checks, counter consumption,
 * voucher accounting, ledger posting and the payment record. Rejections are saved like settlements, so
 * every decision can be looked up later. If two uploads of the same payment (or two payments that reuse a
 * counter) arrive at the same moment, the database's unique keys make one of them fail; that one rolls back
 * and is retried, and the retry sees the winner's rows.
 */
@Service
public class SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);
    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate transactions;
    private final EntityManager entityManager;
    private final DeviceService deviceService;
    private final DeviceRepository devices;
    private final OfflinePaymentRepository payments;
    private final DeviceCounterRepository counters;
    private final AccountRepository accounts;
    private final LedgerService ledger;
    private final OfflineUpiProperties.Settlement config;
    private final Clock clock;

    public SettlementService(TransactionTemplate transactions, EntityManager entityManager,
                             DeviceService deviceService, DeviceRepository devices, OfflinePaymentRepository payments,
                             DeviceCounterRepository counters, AccountRepository accounts, LedgerService ledger,
                             OfflineUpiProperties properties, Clock clock) {
        this.transactions = transactions;
        this.entityManager = entityManager;
        this.deviceService = deviceService;
        this.devices = devices;
        this.payments = payments;
        this.counters = counters;
        this.accounts = accounts;
        this.ledger = ledger;
        this.config = properties.settlement();
        this.clock = clock;
    }

    public SettlementResult settle(SignedPayment signed) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> settleInTransaction(signed));
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS || !ConcurrencyConflicts.isConflict(e)) {
                    throw e;
                }
                log.debug("Concurrent settlement of the same payment (attempt {}), retrying", attempt);
            }
        }
    }

    private SettlementResult settleInTransaction(SignedPayment signed) {
        Instant now = clock.instant();
        PaymentInstruction instruction = signed == null ? null : signed.instruction();
        if (!isWellFormed(instruction)) {
            return SettlementResult.rejected(null, RejectionReason.MALFORMED);
        }

        Device device = devices.findById(instruction.deviceId()).orElse(null);
        if (device == null) {
            return SettlementResult.rejected(instruction.paymentId(), RejectionReason.UNKNOWN_DEVICE);
        }
        if (!PaymentPackets.verify(signed, deviceService.publicKey(device))) {
            // Do not freeze: anyone can forge a payment naming someone else's device id.
            recordFraud(device.getId(), FraudType.BAD_SIGNATURE, instruction.paymentId(),
                    "Payment is not signed by the device it names", now);
            return SettlementResult.rejected(instruction.paymentId(), RejectionReason.BAD_SIGNATURE);
        }
        String instructionHash = PaymentPackets.instructionHash(instruction);

        // The same payment uploaded again (for example by both the merchant and the payer).
        OfflinePayment existing = payments.findById(instruction.paymentId()).orElse(null);
        if (existing != null) {
            if (existing.getInstructionHash().equals(instructionHash)) {
                return SettlementResult.duplicate(instruction.paymentId());
            }
            freezeForFraud(device, FraudType.DOUBLE_SPEND, instruction.paymentId(),
                    "Payment id " + instruction.paymentId() + " signed twice with different content", now);
            return SettlementResult.rejected(instruction.paymentId(), RejectionReason.DOUBLE_SPEND);
        }

        if (!device.isActive()) {
            return reject(instruction, instructionHash, RejectionReason.DEVICE_BLOCKED, now);
        }
        if (!device.getOwnerVpa().equals(instruction.payerVpa())) {
            return reject(instruction, instructionHash, RejectionReason.PAYER_MISMATCH, now);
        }
        if (instruction.amountPaise() <= 0 || instruction.payeeVpa().equals(instruction.payerVpa())) {
            return reject(instruction, instructionHash, RejectionReason.INVALID_AMOUNT, now);
        }
        Instant signedAt = Instant.ofEpochMilli(instruction.createdAtEpochMs());
        if (signedAt.isAfter(now.plus(config.clockSkew()))) {
            return reject(instruction, instructionHash, RejectionReason.FUTURE_DATED, now);
        }
        if (signedAt.isBefore(now.minus(config.maxPaymentAge()))) {
            return reject(instruction, instructionHash, RejectionReason.STALE, now);
        }

        // The double-spend guard. The payment id is new (a repeated id was handled above), so this is a
        // second, different payment signed with a counter value the device already used.
        DeviceCounter spent = counters.findById(new DeviceCounter.Key(instruction.deviceId(), instruction.counter()))
                .orElse(null);
        if (spent != null) {
            freezeForFraud(device, FraudType.DOUBLE_SPEND, instruction.paymentId(),
                    "Counter " + instruction.counter() + " already spent by payment " + spent.getPaymentId(), now);
            return reject(instruction, instructionHash, RejectionReason.DOUBLE_SPEND, now);
        }
        entityManager.persist(new DeviceCounter(instruction.deviceId(), instruction.counter(),
                instruction.paymentId()));

        // Lock the voucher row so two payments against it cannot both spend the same remaining balance.
        Voucher voucher = instruction.voucherSerial() == null ? null
                : entityManager.find(Voucher.class, instruction.voucherSerial(), LockModeType.PESSIMISTIC_WRITE);
        if (voucher == null || !voucher.getDeviceId().equals(instruction.deviceId())) {
            return reject(instruction, instructionHash, RejectionReason.UNKNOWN_VOUCHER, now);
        }
        if (voucher.getStatus() != VoucherStatus.ACTIVE) {
            return reject(instruction, instructionHash, RejectionReason.VOUCHER_CLOSED, now);
        }
        if (signedAt.isBefore(voucher.getIssuedAt()) || signedAt.isAfter(voucher.getExpiresAt())) {
            return reject(instruction, instructionHash, RejectionReason.VOUCHER_EXPIRED, now);
        }
        boolean cumulativeInconsistent = instruction.cumulativeSpentPaise() < instruction.amountPaise()
                || instruction.cumulativeSpentPaise() > voucher.getLimitPaise();
        if (cumulativeInconsistent || instruction.amountPaise() > voucher.remainingPaise()) {
            // An honest phone never signs past its voucher, so this is proof of a modified app.
            freezeForFraud(device, FraudType.OVERSPEND, instruction.paymentId(),
                    "Signed " + instruction.amountPaise() + " paise (cumulative " + instruction.cumulativeSpentPaise()
                            + ") against voucher " + voucher.getSerial() + " with " + voucher.remainingPaise()
                            + " of " + voucher.getLimitPaise() + " remaining", now);
            return reject(instruction, instructionHash, RejectionReason.OVERSPEND, now);
        }

        Optional<Long> payeeAccount = accounts.findIdByVpaAndKind(instruction.payeeVpa(), AccountKind.MAIN);
        if (payeeAccount.isEmpty()) {
            return reject(instruction, instructionHash, RejectionReason.UNKNOWN_PAYEE, now);
        }
        long escrowAccount = accounts.findIdByVpaAndKind(instruction.payerVpa(), AccountKind.OFFLINE_ESCROW)
                .orElseThrow(() -> new IllegalStateException("Payer " + instruction.payerVpa() + " has no escrow"));
        try {
            ledger.post(TxnType.OFFLINE_PAYMENT, instruction.paymentId(),
                    Leg.debit(escrowAccount, instruction.amountPaise()),
                    Leg.credit(payeeAccount.get(), instruction.amountPaise()));
        } catch (InsufficientFundsException e) {
            return reject(instruction, instructionHash, RejectionReason.INSUFFICIENT_ESCROW, now);
        }
        voucher.recordSettlement(instruction.amountPaise());

        entityManager.persist(new OfflinePayment(instruction, instructionHash, PaymentStatus.SETTLED, null, now));
        return SettlementResult.settled(instruction.paymentId());
    }

    private SettlementResult reject(PaymentInstruction instruction, String instructionHash, RejectionReason reason,
                                    Instant now) {
        entityManager.persist(new OfflinePayment(instruction, instructionHash, PaymentStatus.REJECTED, reason, now));
        return SettlementResult.rejected(instruction.paymentId(), reason);
    }

    private void freezeForFraud(Device device, FraudType type, String paymentId, String details, Instant now) {
        device.freeze(type + ": " + details);
        recordFraud(device.getId(), type, paymentId, details, now);
    }

    private void recordFraud(String deviceId, FraudType type, String paymentId, String details, Instant now) {
        entityManager.persist(new FraudAlert(deviceId, type, paymentId, details, now));
        log.warn("Fraud alert {} for device {}: {}", type, deviceId, details);
    }

    private static boolean isWellFormed(PaymentInstruction instruction) {
        return instruction != null
                && notBlank(instruction.paymentId(), 64)
                && notBlank(instruction.deviceId(), 36)
                && notBlank(instruction.payerVpa(), 100)
                && notBlank(instruction.payeeVpa(), 100)
                && (instruction.voucherSerial() == null || instruction.voucherSerial().length() <= 40)
                && instruction.counter() >= 0;
    }

    private static boolean notBlank(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }
}
