package com.offlineupi.gateway.dedupe;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Shared across gateway replicas. Fails open: if Redis is down, packets pass and settlement de-duplicates. */
public class RedisDuplicateFilter implements DuplicateFilter {

    private static final Logger log = LoggerFactory.getLogger(RedisDuplicateFilter.class);
    private static final String PREFIX = "pkt:";

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Counter failOpen;

    public RedisDuplicateFilter(StringRedisTemplate redis, Duration ttl, MeterRegistry meters) {
        this.redis = redis;
        this.ttl = ttl;
        this.failOpen = Counter.builder("offlineupi.gateway.dedupe.fail_open")
                .description("Packets let through because Redis was unavailable")
                .register(meters);
    }

    @Override
    public boolean markIfFirst(String packetHash) {
        try {
            Boolean first = redis.opsForValue().setIfAbsent(PREFIX + packetHash, "1", ttl);
            return !Boolean.FALSE.equals(first);
        } catch (RuntimeException e) {
            failOpen.increment();
            log.debug("Redis unavailable, letting packet through: {}", e.toString());
            return true;
        }
    }

    @Override
    public void forget(String packetHash) {
        try {
            redis.delete(PREFIX + packetHash);
        } catch (RuntimeException e) {
            log.debug("Could not forget packet {}: {}", packetHash, e.toString());
        }
    }
}
