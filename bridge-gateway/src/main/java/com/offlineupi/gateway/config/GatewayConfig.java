package com.offlineupi.gateway.config;

import com.offlineupi.common.model.Topics;
import com.offlineupi.gateway.dedupe.DuplicateFilter;
import com.offlineupi.gateway.dedupe.InMemoryDuplicateFilter;
import com.offlineupi.gateway.dedupe.RedisDuplicateFilter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class GatewayConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Keyed by packet hash, so every copy of a packet lands on the same partition and settlement consumer. */
    @Bean
    NewTopic packetsIngestedTopic() {
        return TopicBuilder.name(Topics.PACKETS_INGESTED).partitions(12).replicas(1).build();
    }

    @Bean
    DuplicateFilter duplicateFilter(GatewayProperties properties, ObjectProvider<StringRedisTemplate> redis,
                                    MeterRegistry meters) {
        if ("memory".equalsIgnoreCase(properties.dedupe())) {
            return new InMemoryDuplicateFilter(200_000);
        }
        return new RedisDuplicateFilter(redis.getObject(), properties.dedupeTtl(), meters);
    }
}
