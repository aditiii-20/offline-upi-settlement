package com.offlineupi.gateway.ingest;

import com.offlineupi.common.model.Topics;
import java.util.concurrent.CompletableFuture;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Hands an ingested packet to the settlement queue. The future completes when Kafka has it (acks=all). */
public interface PacketPublisher {

    CompletableFuture<?> publish(String packetHash, String message);

    @Component
    class KafkaPacketPublisher implements PacketPublisher {

        private final KafkaTemplate<String, String> kafka;

        KafkaPacketPublisher(KafkaTemplate<String, String> kafka) {
            this.kafka = kafka;
        }

        @Override
        public CompletableFuture<?> publish(String packetHash, String message) {
            return kafka.send(Topics.PACKETS_INGESTED, packetHash, message);
        }
    }
}
