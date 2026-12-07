package com.offlineupi.settlement.settlement;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Hashing;
import com.offlineupi.common.json.JsonException;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SettlementEvent;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.Topics;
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
import com.offlineupi.settlement.domain.ProcessedPacket;
import com.offlineupi.settlement.domain.ProcessedPacketRepository;
import com.offlineupi.settlement.domain.RejectionReason;
import com.offlineupi.settlement.domain.TxnType;
import com.offlineupi.settlement.domain.Voucher;
import com.offlineupi.settlement.domain.VoucherStatus;
import com.offlineupi.settlement.keys.KeyService;
import com.offlineupi.settlement.ledger.InsufficientFundsException;
import com.offlineupi.settlement.ledger.LedgerService;
import com.offlineupi.settlement.ledger.LedgerService.Leg;
import com.offlineupi.settlement.outbox.OutboxService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Settles one mesh packet exactly once. See docs/ARCHITECTURE.md section 4 for the decision table.
 *
 * <p>Everything for one packet happens in one database transaction: idempotency record, fraud checks,
 * counter consumption, voucher accounting, ledger posting and outbox event. Rejections are ordinary results
 * that commit, so every decision is auditable. Races between copies of a packet, or between two payments that
 * reuse a counter, surface as unique-key violations; the loser rolls back and is retried, and the retry sees
 * the winner's rows.
 */
@Service
public class SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);
    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate transactions;
    private final EntityManager entityManager;
    private final KeyService keys;
    private final DeviceService deviceService;
    private final DeviceRepository devices;
    private final OfflinePaymentRepository payments;
    private final DeviceCounterRepository counters;
    private final ProcessedPacketRepository processedPackets;
    private final AccountRepository accounts;
    private final LedgerService ledger;
    private final OutboxService outbox;
    private final OfflineUpiProperties.Settlement config;
    private final Clock clock;
    private final MeterRegistry meters;
    private final Timer settlementTimer;

    public SettlementService(TransactionTemplate transactions, EntityManager entityManager, KeyService keys,
                             DeviceService deviceService, DeviceRepository devices, OfflinePaymentRepository payments,
                             DeviceCounterRepository counters, ProcessedPacketRepository processedPackets,
                             AccountRepository accounts, LedgerService ledger, OutboxService outbox,
                             OfflineUpiProperties properties, Clock clock, MeterRegistry meters) {
        this.transactions = transactions;
        this.entityManager = entityManager;
        this.keys = keys;
        this.deviceService = deviceService;
        this.devices = devices;
        this.payments = payments;
        this.counters = counters;
        this.processedPackets = processedPackets;
        this.accounts = accounts;
        this.ledger = ledger;
        this.outbox = outbox;
        this.config = properties.settlement();
        this.clock = clock;
        this.meters = meters;
        this.settlementTimer = Timer.builder("offlineupi.settlement.duration")
                .description("Time to settle one packet, including retries")
                .register(meters);
    }

    public SettlementResult settle(IngestedPacket ingested) {
        if (ingested == null || ingested.packet() == null) {
            throw new IllegalArgumentException("Ingested message carries no packet");
        }
        SettlementResult result = settlementTimer.record(() -> settleWithRetry(ingested));
        Counter.builder("offlineupi.settlement.packets")
                .tag("outcome", result.outcome().name())
                .tag("reason", result.reason() == null ? "none" : result.reason().name())
                .register(meters)
                .increment();
        return result;
    }

    private SettlementResult settleWithRetry(IngestedPacket ingested) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> settleInTransaction(ingested));
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS || !ConcurrencyConflicts.isConflict(e)) {
                    throw e;
                }
                log.debug("Concurrent settlement of packet {} (attempt {}), retrying", ingested.packetHash(), attempt);
            }
        }
    }

    /** Per-packet state shared by the helper methods below. */
    private record Context(IngestedPacket ingested, String packetHash, Instant now) {
    }

    private SettlementResult settleInTransaction(IngestedPacket ingested) {
        MeshPacket packet = ingested.packet();
        Context ctx = new Context(ingested, packetHashOf(packet), clock.instant());

        if (processedPackets.existsById(ctx.packetHash())) {
            return SettlementResult.duplicate(null);
        }

        Optional<PrivateKey> serverKey = keys.packetDecryptionKey(packet.keyId());
        if (serverKey.isEmpty()) {
            return rejectUnattributed(ctx, RejectionReason.UNKNOWN_KEY);
        }
        SignedPayment signed;
        try {
            signed = PaymentPackets.open(packet, serverKey.get());
        } catch (CryptoException | JsonException e) {
            return rejectUnattributed(ctx, RejectionReason.TAMPERED);
        }
        PaymentInstruction instruction = signed.instruction();
        if (!isWellFormed(instruction)) {
            return rejectUnattributed(ctx, RejectionReason.TAMPERED);
        }

        Device device = devices.findById(instruction.deviceId()).orElse(null);
        if (device == null) {
            return rejectUnattributed(ctx, RejectionReason.UNKNOWN_DEVICE);
        }
        if (!PaymentPackets.verify(signed, deviceService.publicKey(device))) {
            // Do not freeze: anyone can forge a packet naming a victim's device id.
            recordFraud(device.getId(), FraudType.BAD_SIGNATURE, instruction.paymentId(),
                    "Packet " + ctx.packetHash() + " is not signed by the device it names", ctx.now());
            return rejectUnattributed(ctx, RejectionReason.BAD_SIGNATURE);
        }
        String instructionHash = PaymentPackets.instructionHash(instruction);

        // A second copy of an already-processed payment, re-sealed into a different packet.
        OfflinePayment existing = payments.findById(instruction.paymentId()).orElse(null);
        if (existing != null) {
            if (existing.getInstructionHash().equals(instructionHash)) {
                recordPacket(ctx, instruction.paymentId(), "DUPLICATE", null);
                return SettlementResult.duplicate(instruction.paymentId());
            }
            freezeForFraud(device, FraudType.DOUBLE_SPEND, instruction.paymentId(),
                    "Payment id " + instruction.paymentId() + " signed twice with different content", ctx.now());
            recordPacket(ctx, instruction.paymentId(), "REJECTED", RejectionReason.DOUBLE_SPEND);
            return SettlementResult.rejected(instruction.paymentId(), RejectionReason.DOUBLE_SPEND);
        }

        if (!device.isActive()) {
            return reject(ctx, instruction, instructionHash, RejectionReason.DEVICE_BLOCKED);
        }
        if (!device.getOwnerVpa().equals(instruction.payerVpa())) {
            return reject(ctx, instruction, instructionHash, RejectionReason.PAYER_MISMATCH);
        }
        if (instruction.amountPaise() <= 0 || instruction.payeeVpa().equals(instruction.payerVpa())) {
            return reject(ctx, instruction, instructionHash, RejectionReason.INVALID_AMOUNT);
        }
        Instant signedAt = Instant.ofEpochMilli(instruction.createdAtEpochMs());
        if (signedAt.isAfter(ctx.now().plus(config.clockSkew()))) {
            return reject(ctx, instruction, instructionHash, RejectionReason.FUTURE_DATED);
        }
        if (signedAt.isBefore(ctx.now().minus(config.maxPacketAge()))) {
            return reject(ctx, instruction, instructionHash, RejectionReason.STALE);
        }

        // The double-spend guard. The payment id differs (same id was handled above), so this is a second,
        // different payment signed with an already-spent counter.
        DeviceCounter spent = counters.findById(new DeviceCounter.Key(instruction.deviceId(), instruction.counter()))
                .orElse(null);
        if (spent != null) {
            freezeForFraud(device, FraudType.DOUBLE_SPEND, instruction.paymentId(),
                    "Counter " + instruction.counter() + " already spent by payment " + spent.getPaymentId(),
                    ctx.now());
            return reject(ctx, instruction, instructionHash, RejectionReason.DOUBLE_SPEND);
        }
        entityManager.persist(new DeviceCounter(instruction.deviceId(), instruction.counter(),
                instruction.paymentId()));

        Voucher voucher = instruction.voucherSerial() == null ? null
                : entityManager.find(Voucher.class, instruction.voucherSerial(), LockModeType.PESSIMISTIC_WRITE);
        if (voucher == null || !voucher.getDeviceId().equals(instruction.deviceId())) {
            return reject(ctx, instruction, instructionHash, RejectionReason.UNKNOWN_VOUCHER);
        }
        if (voucher.getStatus() != VoucherStatus.ACTIVE) {
            return reject(ctx, instruction, instructionHash, RejectionReason.VOUCHER_CLOSED);
        }
        if (signedAt.isBefore(voucher.getIssuedAt()) || signedAt.isAfter(voucher.getExpiresAt())) {
            return reject(ctx, instruction, instructionHash, RejectionReason.VOUCHER_EXPIRED);
        }
        boolean cumulativeInconsistent = instruction.cumulativeSpentPaise() < instruction.amountPaise()
                || instruction.cumulativeSpentPaise() > voucher.getLimitPaise();
        if (cumulativeInconsistent || instruction.amountPaise() > voucher.remainingPaise()) {
            // An honest phone never signs past its voucher, so this is proof of a modified client.
            freezeForFraud(device, FraudType.OVERSPEND, instruction.paymentId(),
                    "Signed " + instruction.amountPaise() + " paise (cumulative " + instruction.cumulativeSpentPaise()
                            + ") against voucher " + voucher.getSerial() + " with " + voucher.remainingPaise()
                            + " of " + voucher.getLimitPaise() + " remaining", ctx.now());
            return reject(ctx, instruction, instructionHash, RejectionReason.OVERSPEND);
        }

        Optional<Long> payeeAccount = accounts.findIdByVpaAndKind(instruction.payeeVpa(), AccountKind.MAIN);
        if (payeeAccount.isEmpty()) {
            return reject(ctx, instruction, instructionHash, RejectionReason.UNKNOWN_PAYEE);
        }
        long escrowAccount = accounts.findIdByVpaAndKind(instruction.payerVpa(), AccountKind.OFFLINE_ESCROW)
                .orElseThrow(() -> new IllegalStateException("Payer " + instruction.payerVpa() + " has no escrow"));
        try {
            ledger.post(TxnType.OFFLINE_PAYMENT, instruction.paymentId(),
                    Leg.debit(escrowAccount, instruction.amountPaise()),
                    Leg.credit(payeeAccount.get(), instruction.amountPaise()));
        } catch (InsufficientFundsException e) {
            return reject(ctx, instruction, instructionHash, RejectionReason.INSUFFICIENT_ESCROW);
        }
        voucher.recordSettlement(instruction.amountPaise());

        entityManager.persist(new OfflinePayment(instruction, instructionHash, ctx.packetHash(),
                ctx.ingested().bridgeId(), ctx.ingested().hopCount(), PaymentStatus.SETTLED, null, ctx.now()));
        recordPacket(ctx, instruction.paymentId(), "SETTLED", null);
        publish(instruction, PaymentStatus.SETTLED, null, ctx.now());
        return SettlementResult.settled(instruction.paymentId());
    }

    private SettlementResult reject(Context ctx, PaymentInstruction instruction, String instructionHash,
                                    RejectionReason reason) {
        entityManager.persist(new OfflinePayment(instruction, instructionHash, ctx.packetHash(),
                ctx.ingested().bridgeId(), ctx.ingested().hopCount(), PaymentStatus.REJECTED, reason, ctx.now()));
        recordPacket(ctx, instruction.paymentId(), "REJECTED", reason);
        publish(instruction, PaymentStatus.REJECTED, reason, ctx.now());
        return SettlementResult.rejected(instruction.paymentId(), reason);
    }

    /** The packet cannot be trusted to name a real payment, so only the packet itself is recorded. */
    private SettlementResult rejectUnattributed(Context ctx, RejectionReason reason) {
        recordPacket(ctx, null, "REJECTED", reason);
        return SettlementResult.rejected(null, reason);
    }

    private void recordPacket(Context ctx, String paymentId, String outcome, RejectionReason reason) {
        entityManager.persist(new ProcessedPacket(ctx.packetHash(), paymentId, outcome, reason,
                ctx.ingested().bridgeId(), ctx.now()));
    }

    private void freezeForFraud(Device device, FraudType type, String paymentId, String details, Instant now) {
        device.freeze(type + ": " + details);
        recordFraud(device.getId(), type, paymentId, details, now);
    }

    private void recordFraud(String deviceId, FraudType type, String paymentId, String details, Instant now) {
        entityManager.persist(new FraudAlert(deviceId, type, paymentId, details, now));
        meters.counter("offlineupi.fraud.alerts", "type", type.name()).increment();
        log.warn("Fraud alert {} for device {}: {}", type, deviceId, details);
    }

    private void publish(PaymentInstruction instruction, PaymentStatus status, RejectionReason reason, Instant now) {
        outbox.enqueue(Topics.SETTLEMENT_EVENTS, instruction.paymentId(), new SettlementEvent(
                UUID.randomUUID().toString(), instruction.paymentId(), instruction.payerVpa(),
                instruction.payeeVpa(), instruction.amountPaise(), status.name(),
                reason == null ? null : reason.name(), now.toEpochMilli()));
    }

    private static String packetHashOf(MeshPacket packet) {
        try {
            return PaymentPackets.packetHash(packet);
        } catch (CryptoException e) {
            // Not even Base64: still give it a stable identity so repeats are recognised.
            return Hashing.sha256Hex(String.valueOf(packet.ciphertext()).getBytes(StandardCharsets.UTF_8));
        }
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
