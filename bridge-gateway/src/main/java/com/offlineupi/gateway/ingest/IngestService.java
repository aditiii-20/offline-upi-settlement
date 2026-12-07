package com.offlineupi.gateway.ingest;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.protocol.PaymentPackets;
import com.offlineupi.gateway.config.GatewayProperties;
import com.offlineupi.gateway.dedupe.DuplicateFilter;
import com.offlineupi.gateway.ingest.IngestModels.IngestResponse;
import com.offlineupi.gateway.ingest.IngestModels.Rejected;
import com.offlineupi.gateway.ingest.IngestModels.UploadedPacket;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

/**
 * Validates, de-duplicates and hands packets to Kafka. Never decrypts: the gateway cannot read payments,
 * so a compromised gateway can drop packets but cannot alter or forge them.
 */
@Service
public class IngestService {

    private static final int MAX_TTL = 16;

    private final PacketPublisher publisher;
    private final DuplicateFilter duplicates;
    private final RateLimiterRegistry rateLimiters;
    private final Bulkhead bulkhead;
    private final CircuitBreaker kafkaBreaker;
    private final GatewayProperties properties;
    private final Clock clock;
    private final MeterRegistry meters;

    public IngestService(PacketPublisher publisher, DuplicateFilter duplicates,
                         RateLimiterRegistry rateLimiters, BulkheadRegistry bulkheads,
                         CircuitBreakerRegistry circuitBreakers, GatewayProperties properties, Clock clock,
                         MeterRegistry meters) {
        this.publisher = publisher;
        this.duplicates = duplicates;
        this.rateLimiters = rateLimiters;
        this.bulkhead = bulkheads.bulkhead("ingest");
        this.kafkaBreaker = circuitBreakers.circuitBreaker("kafka");
        this.properties = properties;
        this.clock = clock;
        this.meters = meters;
    }

    private record Pending(String packetHash, String message) {
    }

    public IngestResponse ingest(String bridgeId, List<UploadedPacket> uploads) {
        if (uploads.size() > properties.maxBatchSize()) {
            throw new IngestException.BadRequest("Batch exceeds " + properties.maxBatchSize() + " packets");
        }
        RateLimiter limiter = rateLimiters.rateLimiter("bridge-" + bridgeId, "bridge");
        if (!limiter.acquirePermission(uploads.size())) {
            counter("rate_limited", bridgeId).increment(uploads.size());
            throw new IngestException.RateLimited();
        }
        if (!bulkhead.tryAcquirePermission()) {
            throw new IngestException.Overloaded("Gateway is at capacity");
        }
        try {
            return accept(bridgeId, uploads);
        } finally {
            bulkhead.onComplete();
        }
    }

    private IngestResponse accept(String bridgeId, List<UploadedPacket> uploads) {
        long now = clock.millis();
        List<Rejected> rejected = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        Set<String> inThisBatch = new HashSet<>();
        int duplicateCount = 0;

        for (UploadedPacket upload : uploads) {
            MeshPacket packet = new MeshPacket(upload.packetId(), upload.keyId(), upload.ttl(),
                    upload.createdAtEpochMs(), upload.ciphertext());
            String problem = validate(upload, now);
            if (problem != null) {
                rejected.add(new Rejected(upload.packetId(), problem));
                continue;
            }
            String hash = PaymentPackets.packetHash(packet);
            if (!inThisBatch.add(hash) || !duplicates.markIfFirst(hash)) {
                duplicateCount++;
                continue;
            }
            pending.add(new Pending(hash,
                    Json.write(new IngestedPacket(hash, bridgeId, upload.hopCount(), now, packet))));
        }

        if (!pending.isEmpty()) {
            try {
                kafkaBreaker.executeCallable(() -> publish(pending));
            } catch (Exception e) {
                // Nothing in this batch is acknowledged, so un-mark it: the bridge will retry the whole batch.
                pending.forEach(p -> duplicates.forget(p.packetHash()));
                counter("publish_failed", bridgeId).increment(pending.size());
                throw new IngestException.Overloaded("Settlement queue unavailable, retry later");
            }
        }
        counter("accepted", bridgeId).increment(pending.size());
        counter("duplicate", bridgeId).increment(duplicateCount);
        counter("rejected", bridgeId).increment(rejected.size());
        return new IngestResponse(pending.size(), duplicateCount, rejected);
    }

    private Void publish(List<Pending> pending) throws Exception {
        CompletableFuture<?>[] sends = pending.stream()
                .map(p -> publisher.publish(p.packetHash(), p.message()))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(sends).get(properties.publishTimeout().toMillis(), TimeUnit.MILLISECONDS);
        return null;
    }

    private String validate(UploadedPacket upload, long now) {
        if (upload.ciphertext().length() > properties.maxPacketBytes() * 4 / 3 + 4) {
            return "TOO_LARGE";
        }
        if (upload.ttl() > MAX_TTL) {
            return "BAD_TTL";
        }
        if (upload.createdAtEpochMs() > now + properties.timestampSkew().toMillis()) {
            return "FUTURE_DATED";
        }
        try {
            PaymentPackets.ciphertextBytes(new MeshPacket(upload.packetId(), upload.keyId(), upload.ttl(),
                    upload.createdAtEpochMs(), upload.ciphertext()));
        } catch (CryptoException e) {
            return "MALFORMED";
        }
        return null;
    }

    private Counter counter(String result, String bridgeId) {
        return Counter.builder("offlineupi.gateway.packets")
                .tag("result", result)
                .tag("bridge", bridgeId)
                .register(meters);
    }
}
