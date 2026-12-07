package com.offlineupi.settlement.voucher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class VoucherExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(VoucherExpiryJob.class);

    private final VoucherService vouchers;

    VoucherExpiryJob(VoucherService vouchers) {
        this.vouchers = vouchers;
    }

    @Scheduled(fixedDelayString = "${offlineupi.vouchers.expiry-check-interval-ms:60000}", initialDelay = 30_000)
    void closeExpired() {
        try {
            vouchers.closeExpiredVouchers();
        } catch (RuntimeException e) {
            log.warn("Voucher expiry run failed, will retry: {}", e.toString());
        }
    }
}
