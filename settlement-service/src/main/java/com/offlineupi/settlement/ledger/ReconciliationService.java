package com.offlineupi.settlement.ledger;

import com.offlineupi.settlement.domain.Account;
import com.offlineupi.settlement.domain.AccountKind;
import com.offlineupi.settlement.domain.AccountRepository;
import com.offlineupi.settlement.domain.EntryDirection;
import com.offlineupi.settlement.domain.LedgerEntryRepository;
import com.offlineupi.settlement.domain.VoucherRepository;
import com.offlineupi.settlement.domain.VoucherStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Proves the ledger is internally consistent. Runs nightly and on demand. */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final VoucherRepository vouchers;
    private final Clock clock;
    private final AtomicLong lastMismatchCount = new AtomicLong();

    public ReconciliationService(AccountRepository accounts, LedgerEntryRepository entries, VoucherRepository vouchers,
                                 Clock clock, MeterRegistry meters) {
        this.accounts = accounts;
        this.entries = entries;
        this.vouchers = vouchers;
        this.clock = clock;
        Gauge.builder("offlineupi.reconciliation.mismatches", lastMismatchCount, AtomicLong::get)
                .description("Invariant violations found by the last reconciliation run")
                .register(meters);
    }

    public record Report(
            Instant checkedAt,
            long totalDebitsPaise,
            long totalCreditsPaise,
            long sumOfBalancesPaise,
            long escrowBalancePaise,
            long outstandingVoucherPaise,
            List<String> mismatches) {

        public boolean balanced() {
            return mismatches.isEmpty();
        }
    }

    @Transactional(readOnly = true)
    public Report run() {
        List<String> mismatches = new ArrayList<>();
        long debits = entries.sumByDirection(EntryDirection.DEBIT);
        long credits = entries.sumByDirection(EntryDirection.CREDIT);
        if (debits != credits) {
            mismatches.add("Total debits " + debits + " != total credits " + credits);
        }

        Map<Long, Long> netByAccount = new HashMap<>();
        for (Object[] row : entries.sumsByAccountAndDirection()) {
            long accountId = ((Number) row[0]).longValue();
            EntryDirection direction = (EntryDirection) row[1];
            long sum = ((Number) row[2]).longValue();
            netByAccount.merge(accountId, direction.signed(sum), Long::sum);
        }
        long sumOfBalances = 0;
        long escrow = 0;
        for (Account account : accounts.findAll()) {
            sumOfBalances += account.getBalancePaise();
            if (account.getKind() == AccountKind.OFFLINE_ESCROW) {
                escrow += account.getBalancePaise();
            }
            long fromEntries = netByAccount.getOrDefault(account.getId(), 0L);
            if (fromEntries != account.getBalancePaise()) {
                mismatches.add("Account " + account.getVpa() + "/" + account.getKind() + " balance "
                        + account.getBalancePaise() + " != ledger " + fromEntries);
            }
        }
        if (sumOfBalances != 0) {
            mismatches.add("Sum of all balances is " + sumOfBalances + ", expected 0");
        }
        long outstanding = vouchers.totalOutstanding(VoucherStatus.ACTIVE);
        if (escrow != outstanding) {
            mismatches.add("Escrow " + escrow + " != outstanding voucher value " + outstanding);
        }

        lastMismatchCount.set(mismatches.size());
        return new Report(clock.instant(), debits, credits, sumOfBalances, escrow, outstanding, List.copyOf(mismatches));
    }

    @Scheduled(cron = "${offlineupi.reconciliation.cron:0 0 2 * * *}")
    public void nightly() {
        Report report = run();
        if (report.balanced()) {
            log.info("Reconciliation passed: {} paise debited and credited", report.totalDebitsPaise());
        } else {
            log.error("RECONCILIATION FAILED: {}", report.mismatches());
        }
    }
}
