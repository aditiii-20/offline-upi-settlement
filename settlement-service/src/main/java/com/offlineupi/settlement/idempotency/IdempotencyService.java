package com.offlineupi.settlement.idempotency;

import com.offlineupi.common.crypto.Hashing;
import com.offlineupi.common.json.Json;
import com.offlineupi.settlement.domain.IdempotencyRecord;
import com.offlineupi.settlement.domain.IdempotencyRecordRepository;
import com.offlineupi.settlement.error.ApiException;
import com.offlineupi.settlement.settlement.ConcurrencyConflicts;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a money-moving action at most once per Idempotency-Key.
 *
 * <p>The key row is inserted and flushed <em>before</em> the action, in the same transaction. A concurrent
 * request with the same key blocks on that primary key, gets a unique-key violation once the first one
 * commits, and is retried; the retry finds the committed row and replays its response. If the action fails,
 * the key row rolls back with it, so the client may retry the same key.
 */
@Service
public class IdempotencyService {

    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate transactions;
    private final EntityManager entityManager;
    private final IdempotencyRecordRepository records;
    private final Clock clock;

    public IdempotencyService(TransactionTemplate transactions, EntityManager entityManager,
                              IdempotencyRecordRepository records, Clock clock) {
        this.transactions = transactions;
        this.entityManager = entityManager;
        this.records = records;
        this.clock = clock;
    }

    /** The response, and whether it was replayed from an earlier request with the same key. */
    public record Outcome<T>(T response, boolean replayed) {
    }

    public <T> Outcome<T> execute(String key, String operation, String requestFingerprint, Class<T> responseType,
                                  Supplier<T> action) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 1-64 characters");
        }
        String requestHash = Hashing.sha256Hex(requestFingerprint.getBytes(StandardCharsets.UTF_8));
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> once(key, operation, requestHash, responseType, action));
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS || !ConcurrencyConflicts.isConflict(e)) {
                    throw e;
                }
            }
        }
    }

    private <T> Outcome<T> once(String key, String operation, String requestHash, Class<T> responseType,
                                Supplier<T> action) {
        IdempotencyRecord existing = records.findById(key).orElse(null);
        if (existing != null) {
            if (!existing.matches(operation, requestHash)) {
                throw ApiException.unprocessable("IDEMPOTENCY_KEY_REUSED",
                        "Idempotency-Key " + key + " was already used for a different request");
            }
            return new Outcome<>(Json.read(existing.getResponseJson(), responseType), true);
        }
        IdempotencyRecord record = new IdempotencyRecord(key, operation, requestHash, clock.instant());
        entityManager.persist(record);
        entityManager.flush(); // claim the key now, before any money moves
        T response = action.get();
        record.complete(Json.write(response));
        return new Outcome<>(response, false);
    }
}
