package com.offlineupi.settlement.voucher;

import com.offlineupi.common.crypto.Signatures;
import com.offlineupi.common.model.OfflineVoucher;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.DeviceRequests;
import com.offlineupi.settlement.account.AccountService;
import com.offlineupi.settlement.config.OfflineUpiProperties;
import com.offlineupi.settlement.device.DeviceService;
import com.offlineupi.settlement.domain.AccountKind;
import com.offlineupi.settlement.domain.Device;
import com.offlineupi.settlement.domain.DeviceRepository;
import com.offlineupi.settlement.domain.TxnType;
import com.offlineupi.settlement.domain.Voucher;
import com.offlineupi.settlement.domain.VoucherRepository;
import com.offlineupi.settlement.domain.VoucherStatus;
import com.offlineupi.settlement.error.ApiException;
import com.offlineupi.settlement.keys.KeyService;
import com.offlineupi.settlement.ledger.LedgerService;
import com.offlineupi.settlement.ledger.LedgerService.Leg;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Issues offline vouchers (locking money in escrow) and closes expired ones (refunding what was not spent).
 */
@Service
public class VoucherService {

    private static final Logger log = LoggerFactory.getLogger(VoucherService.class);

    private final DeviceRepository devices;
    private final DeviceService deviceService;
    private final VoucherRepository vouchers;
    private final AccountService accountService;
    private final LedgerService ledger;
    private final KeyService keys;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final OfflineUpiProperties.Vouchers config;
    private final Clock clock;

    public VoucherService(DeviceRepository devices, DeviceService deviceService, VoucherRepository vouchers,
                          AccountService accountService, LedgerService ledger, KeyService keys,
                          EntityManager entityManager, TransactionTemplate transactions,
                          OfflineUpiProperties properties, Clock clock) {
        this.devices = devices;
        this.deviceService = deviceService;
        this.vouchers = vouchers;
        this.accountService = accountService;
        this.ledger = ledger;
        this.keys = keys;
        this.entityManager = entityManager;
        this.transactions = transactions;
        this.config = properties.vouchers();
        this.clock = clock;
    }

    /**
     * Moves {@code amountPaise} from MAIN to OFFLINE_ESCROW and returns a server-signed voucher.
     * The request must be signed by the device key over (deviceId, amount, timestamp), and the timestamp
     * must be fresh and strictly newer than the device's previous request, so captured requests cannot be replayed.
     */
    @Transactional
    public SignedVoucher issue(String deviceId, long amountPaise, long requestTimestampMs, String signature) {
        Device device = devices.findById(deviceId)
                .orElseThrow(() -> ApiException.notFound("DEVICE_NOT_FOUND", "No device " + deviceId));
        boolean signedByDevice = Signatures.verifyBase64(deviceService.publicKey(device),
                DeviceRequests.loadVoucherMessage(deviceId, amountPaise, requestTimestampMs), signature);
        if (!signedByDevice) {
            throw ApiException.unauthorized("BAD_DEVICE_SIGNATURE", "Request is not signed by this device");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (Math.abs(now.toEpochMilli() - requestTimestampMs) > config.requestSkew().toMillis()) {
            throw ApiException.unauthorized("STALE_REQUEST", "Request timestamp is outside the allowed window");
        }
        if (requestTimestampMs <= device.getLastRequestTsMs()) {
            throw ApiException.unauthorized("REPLAYED_REQUEST", "Request timestamp was already used");
        }
        device.acceptRequestTimestamp(requestTimestampMs);
        if (!device.isActive()) {
            throw ApiException.forbidden("DEVICE_" + device.getStatus(), "Device is " + device.getStatus());
        }
        if (amountPaise <= 0 || amountPaise > config.maxVoucherPaise()) {
            throw ApiException.unprocessable("INVALID_AMOUNT",
                    "Voucher amount must be between 1 and " + config.maxVoucherPaise() + " paise");
        }
        long outstanding = vouchers.outstandingForDevice(deviceId, VoucherStatus.ACTIVE);
        if (outstanding + amountPaise > config.maxOutstandingPaise()) {
            throw ApiException.unprocessable("OFFLINE_LIMIT_EXCEEDED",
                    "Device already holds " + outstanding + " paise offline; limit is " + config.maxOutstandingPaise());
        }

        String serial = "V-" + UUID.randomUUID();
        long mainId = accountService.requireId(device.getOwnerVpa(), AccountKind.MAIN);
        long escrowId = accountService.requireId(device.getOwnerVpa(), AccountKind.OFFLINE_ESCROW);
        ledger.post(TxnType.LOAD_OFFLINE, serial, Leg.debit(mainId, amountPaise), Leg.credit(escrowId, amountPaise));

        Instant expiresAt = now.plus(config.validity());
        vouchers.save(new Voucher(serial, deviceId, device.getOwnerVpa(), amountPaise, now, expiresAt));
        KeyService.SigningKey signingKey = keys.voucherSigningKey();
        OfflineVoucher voucher = new OfflineVoucher(serial, deviceId, device.getOwnerVpa(), amountPaise,
                now.toEpochMilli(), expiresAt.toEpochMilli());
        return DeviceRequests.signVoucher(voucher, signingKey.keyId(), signingKey.privateKey());
    }

    /**
     * Closes vouchers whose validity and settlement grace period have both passed, refunding the unspent part
     * of the escrow to the owner's main balance. Each voucher is closed in its own transaction.
     *
     * @return number of vouchers closed
     */
    public int closeExpiredVouchers() {
        Instant cutoff = clock.instant().minus(config.settlementGrace());
        int closed = 0;
        List<String> serials;
        do {
            serials = vouchers.findSerialsExpiredBefore(VoucherStatus.ACTIVE, cutoff, PageRequest.of(0, 100));
            for (String serial : serials) {
                Boolean done = transactions.execute(status -> closeOne(serial));
                if (Boolean.TRUE.equals(done)) {
                    closed++;
                }
            }
        } while (serials.size() == 100);
        if (closed > 0) {
            log.info("Closed {} expired vouchers", closed);
        }
        return closed;
    }

    private boolean closeOne(String serial) {
        // Same lock the settlement engine takes, so a late payment and the refund cannot both spend the remainder.
        Voucher voucher = entityManager.find(Voucher.class, serial, LockModeType.PESSIMISTIC_WRITE);
        if (voucher == null || voucher.getStatus() != VoucherStatus.ACTIVE) {
            return false;
        }
        long remaining = voucher.remainingPaise();
        if (remaining > 0) {
            long escrowId = accountService.requireId(voucher.getPayerVpa(), AccountKind.OFFLINE_ESCROW);
            long mainId = accountService.requireId(voucher.getPayerVpa(), AccountKind.MAIN);
            ledger.post(TxnType.VOUCHER_REFUND, serial, Leg.debit(escrowId, remaining), Leg.credit(mainId, remaining));
        }
        voucher.close(remaining, clock.instant());
        return true;
    }
}
