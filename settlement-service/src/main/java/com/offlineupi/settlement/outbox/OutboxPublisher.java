package com.offlineupi.settlement.outbox;

import com.offlineupi.settlement.config.OfflineUpiProperties;
import com.offlineupi.settlement.domain.OutboxEvent;
import com.offlineupi.settlement.domain.OutboxEventRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Relays committed outbox rows to Kafka. At-least-once: if the process dies after sending but before marking
 * rows published, they are sent again, so consumers de-duplicate on {@code eventId}.
 */
@Component
@ConditionalOnProperty(prefix = "offlineupi.outbox", name = "publisher-enabled", havingValue = "true",
        matchIfMissing = true)
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final int batchSize;

    public OutboxPublisher(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                           TransactionTemplate transactions, Clock clock, OfflineUpiProperties properties,
                           MeterRegistry meters) {
        this.repository = repository;
        this.kafka = kafka;
        this.transactions = transactions;
        this.clock = clock;
        this.batchSize = properties.outbox().batchSize();
        Gauge.builder("offlineupi.outbox.pending", repository, OutboxEventRepository::countByPublishedAtIsNull)
                .description("Outbox events not yet published to Kafka")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${offlineupi.outbox.poll-interval-ms:500}")
    public void publishPending() {
        try {
            Integer published;
            do {
                published = transactions.execute(status -> publishBatch());
            } while (published != null && published == batchSize);
        } catch (RuntimeException e) {
            log.warn("Outbox relay failed, will retry: {}", e.toString());
        }
    }

    private int publishBatch() {
        List<OutboxEvent> batch = repository.claimUnpublished(PageRequest.of(0, batchSize));
        if (batch.isEmpty()) {
            return 0;
        }
        CompletableFuture<?>[] sends = batch.stream()
                .map(event -> kafka.send(event.getTopic(), event.getEventKey(), event.getPayload()))
                .toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(sends).get(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing outbox", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox batch", e);
        }
        Instant now = clock.instant();
        batch.forEach(event -> event.markPublished(now));
        return batch.size();
    }
}
