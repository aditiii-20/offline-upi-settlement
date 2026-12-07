package com.offlineupi.settlement.settlement;

import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.model.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Drains {@code packets.ingested}. Settlement is idempotent, so Kafka redeliveries are harmless. */
@Component
class SettlementConsumer {

    private static final Logger log = LoggerFactory.getLogger(SettlementConsumer.class);

    private final SettlementService settlement;

    SettlementConsumer(SettlementService settlement) {
        this.settlement = settlement;
    }

    @KafkaListener(topics = Topics.PACKETS_INGESTED,
            concurrency = "${offlineupi.settlement.consumer-concurrency:6}")
    void onPacket(String message) {
        IngestedPacket ingested = Json.read(message, IngestedPacket.class);
        SettlementResult result = settlement.settle(ingested);
        log.debug("Packet {} from bridge {}: {}", ingested.packetHash(), ingested.bridgeId(), result);
    }
}
