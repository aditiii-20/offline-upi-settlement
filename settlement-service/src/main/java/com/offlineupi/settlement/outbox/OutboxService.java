package com.offlineupi.settlement.outbox;

import com.offlineupi.common.json.Json;
import com.offlineupi.settlement.domain.OutboxEvent;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records an event in the caller's transaction. It reaches Kafka only if that transaction commits, and it
 * reaches Kafka even if the process dies right after the commit.
 */
@Service
public class OutboxService {

    private final EntityManager entityManager;
    private final Clock clock;

    public OutboxService(EntityManager entityManager, Clock clock) {
        this.entityManager = entityManager;
        this.clock = clock;
    }

    public void enqueue(String topic, String key, Object payload) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Outbox events must be written inside a transaction");
        }
        entityManager.persist(new OutboxEvent(UUID.randomUUID(), topic, key, Json.write(payload), clock.instant()));
    }
}
