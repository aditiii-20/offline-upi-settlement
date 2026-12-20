package com.offlineupi.settlement.settlement;

import java.sql.SQLException;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;

/**
 * Recognises the exceptions a losing transaction gets when it races another one: a unique-key violation,
 * a lock timeout, a deadlock or a stale version. Such a transaction is retried, and on retry it sees the
 * winner's committed rows and classifies itself correctly.
 */
public final class ConcurrencyConflicts {

    private static final Set<String> CONFLICT_EXCEPTION_NAMES = Set.of(
            "org.hibernate.exception.ConstraintViolationException",
            "org.hibernate.exception.LockAcquisitionException",
            "org.hibernate.exception.LockTimeoutException",
            "org.hibernate.StaleStateException",
            "org.hibernate.StaleObjectStateException",
            "org.hibernate.PessimisticLockException",
            "jakarta.persistence.OptimisticLockException",
            "jakarta.persistence.PessimisticLockException",
            "jakarta.persistence.LockTimeoutException",
            "jakarta.persistence.EntityExistsException");

    private ConcurrencyConflicts() {
    }

    public static boolean isConflict(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof DataIntegrityViolationException
                    || t instanceof PessimisticLockingFailureException
                    || t instanceof OptimisticLockingFailureException
                    || CONFLICT_EXCEPTION_NAMES.contains(t.getClass().getName())) {
                return true;
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                // 23xxx integrity violation, 40xxx serialization failure / deadlock,
                // HYT00 H2 lock timeout, 90131 H2 concurrent update
                if (state.startsWith("23") || state.startsWith("40") || state.equals("HYT00")
                        || state.equals("90131")) {
                    return true;
                }
            }
        }
        return false;
    }
}
