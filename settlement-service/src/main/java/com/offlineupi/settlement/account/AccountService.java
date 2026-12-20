package com.offlineupi.settlement.account;

import com.offlineupi.settlement.domain.Account;
import com.offlineupi.settlement.domain.AccountKind;
import com.offlineupi.settlement.domain.AccountRepository;
import com.offlineupi.settlement.domain.TxnType;
import com.offlineupi.settlement.error.ApiException;
import com.offlineupi.settlement.ledger.LedgerService;
import com.offlineupi.settlement.ledger.LedgerService.Leg;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stand-in for the bank's core system: opens accounts and funds them from the external SYSTEM account. */
@Service
public class AccountService {

    public static final String SYSTEM_VPA = "bank-funding@system";

    private final AccountRepository accounts;
    private final LedgerService ledger;
    private final Clock clock;

    public AccountService(AccountRepository accounts, LedgerService ledger, Clock clock) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock;
    }

    public record Balances(String vpa, String holderName, long mainBalancePaise, long offlineEscrowPaise) {
    }

    @Transactional
    public Balances open(String vpa, String holderName, long initialDepositPaise) {
        if (accounts.existsByVpa(vpa)) {
            throw ApiException.conflict("ACCOUNT_EXISTS", "Account " + vpa + " already exists");
        }
        Instant now = clock.instant();
        accounts.save(new Account(vpa, AccountKind.MAIN, holderName, now));
        accounts.save(new Account(vpa, AccountKind.OFFLINE_ESCROW, holderName, now));
        if (initialDepositPaise > 0) {
            deposit(vpa, initialDepositPaise);
        }
        return balances(vpa);
    }

    @Transactional
    public Balances deposit(String vpa, long amountPaise) {
        return deposit(vpa, amountPaise, "deposit:" + vpa);
    }

    /** {@code reference} is stored on the ledger transaction, e.g. the client's Idempotency-Key. */
    @Transactional
    public Balances deposit(String vpa, long amountPaise, String reference) {
        long mainId = requireId(vpa, AccountKind.MAIN);
        long systemId = requireId(SYSTEM_VPA, AccountKind.SYSTEM);
        ledger.post(TxnType.DEPOSIT, reference, Leg.debit(systemId, amountPaise),
                Leg.credit(mainId, amountPaise));
        return balances(vpa);
    }

    @Transactional(readOnly = true)
    public Balances balances(String vpa) {
        List<Account> owned = accounts.findByVpaOrderByKind(vpa);
        if (owned.isEmpty()) {
            throw ApiException.notFound("ACCOUNT_NOT_FOUND", "No account " + vpa);
        }
        long main = 0;
        long escrow = 0;
        for (Account account : owned) {
            if (account.getKind() == AccountKind.MAIN) {
                main = account.getBalancePaise();
            } else if (account.getKind() == AccountKind.OFFLINE_ESCROW) {
                escrow = account.getBalancePaise();
            }
        }
        return new Balances(vpa, owned.getFirst().getHolderName(), main, escrow);
    }

    public long requireId(String vpa, AccountKind kind) {
        return accounts.findIdByVpaAndKind(vpa, kind)
                .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "No " + kind + " account " + vpa));
    }
}
