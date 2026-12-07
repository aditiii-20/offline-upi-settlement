package com.offlineupi.settlement.ledger;

import com.offlineupi.settlement.domain.Account;
import com.offlineupi.settlement.domain.EntryDirection;
import com.offlineupi.settlement.domain.LedgerEntry;
import com.offlineupi.settlement.domain.LedgerTransaction;
import com.offlineupi.settlement.domain.TxnType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The only code allowed to move money. Every posting is a balanced double-entry transaction.
 *
 * <p>Deliberately not {@code @Transactional}: it must join the caller's transaction, and an
 * {@link InsufficientFundsException} must not mark that transaction rollback-only, because the
 * settlement engine turns it into a recorded rejection. All checks happen before any balance changes.
 */
@Service
public class LedgerService {

    private final EntityManager entityManager;
    private final Clock clock;

    public LedgerService(EntityManager entityManager, Clock clock) {
        this.entityManager = entityManager;
        this.clock = clock;
    }

    public record Leg(long accountId, EntryDirection direction, long amountPaise) {

        public static Leg debit(long accountId, long amountPaise) {
            return new Leg(accountId, EntryDirection.DEBIT, amountPaise);
        }

        public static Leg credit(long accountId, long amountPaise) {
            return new Leg(accountId, EntryDirection.CREDIT, amountPaise);
        }
    }

    public UUID post(TxnType type, String reference, Leg... legs) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Ledger postings require an active transaction");
        }
        long debits = 0;
        long credits = 0;
        // TreeMap: accounts are always locked in ascending id order, so concurrent postings cannot deadlock.
        Map<Long, Long> deltas = new TreeMap<>();
        for (Leg leg : legs) {
            if (leg.amountPaise() <= 0) {
                throw new IllegalArgumentException("Ledger amounts must be positive");
            }
            if (leg.direction() == EntryDirection.DEBIT) {
                debits = Math.addExact(debits, leg.amountPaise());
            } else {
                credits = Math.addExact(credits, leg.amountPaise());
            }
            deltas.merge(leg.accountId(), leg.direction().signed(leg.amountPaise()), Long::sum);
        }
        if (legs.length < 2 || debits != credits) {
            throw new IllegalArgumentException("Unbalanced posting: debits " + debits + " != credits " + credits);
        }

        Map<Long, Account> locked = new LinkedHashMap<>();
        for (Long accountId : deltas.keySet()) {
            Account account = entityManager.find(Account.class, accountId, LockModeType.PESSIMISTIC_WRITE);
            if (account == null) {
                throw new IllegalArgumentException("Unknown account " + accountId);
            }
            locked.put(accountId, account);
        }
        for (Map.Entry<Long, Long> delta : deltas.entrySet()) {
            Account account = locked.get(delta.getKey());
            if (!account.getKind().mayGoNegative() && account.getBalancePaise() + delta.getValue() < 0) {
                throw new InsufficientFundsException(account.getVpa(), account.getKind(), -delta.getValue(),
                        account.getBalancePaise());
            }
        }

        deltas.forEach((accountId, delta) -> locked.get(accountId).applyDelta(delta));
        Instant now = clock.instant();
        UUID transactionId = UUID.randomUUID();
        entityManager.persist(new LedgerTransaction(transactionId, type, reference, now));
        for (Leg leg : legs) {
            entityManager.persist(new LedgerEntry(transactionId, leg.accountId(), leg.direction(), leg.amountPaise(),
                    now));
        }
        return transactionId;
    }
}
