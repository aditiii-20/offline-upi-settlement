package com.offlineupi.settlement.config;

import com.offlineupi.common.json.JsonException;
import com.offlineupi.common.model.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    NewTopic packetsIngestedTopic() {
        return TopicBuilder.name(Topics.PACKETS_INGESTED).partitions(12).replicas(1).build();
    }

    @Bean
    NewTopic packetsDeadLetterTopic() {
        return TopicBuilder.name(Topics.PACKETS_DLT).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic settlementEventsTopic() {
        return TopicBuilder.name(Topics.SETTLEMENT_EVENTS).partitions(6).replicas(1).build();
    }

    /**
     * Transient failures (database down, lock timeouts) retry three times; anything still failing, and
     * malformed messages immediately, go to the dead-letter topic so one poison packet cannot block a partition.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafkaOperations) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaOperations,
                (record, exception) -> new TopicPartition(Topics.PACKETS_DLT, -1));
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(500L, 3));
        handler.addNotRetryableExceptions(JsonException.class, IllegalArgumentException.class);
        return handler;
    }
}
