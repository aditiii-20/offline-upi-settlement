package com.offlineupi.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SettlementEvent;
import com.offlineupi.common.model.Topics;
import com.offlineupi.settlement.domain.PaymentStatus;
import com.offlineupi.settlement.support.IntegrationTestBase;
import com.offlineupi.settlement.support.TestPhone;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;

/** The real asynchronous path: Kafka in, settlement, outbox, Kafka out. */
class KafkaPipelineTest extends IntegrationTestBase {

    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private EmbeddedKafkaBroker broker;

    @Test
    void packetPublishedToKafkaIsSettledAndItsEventIsRelayedByTheOutbox() throws Exception {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        PaymentInstruction instruction = alice.instruction(shop, 2_500);
        IngestedPacket ingested = viaBridge(alice.seal(instruction), "bridge-kafka");

        try (Consumer<String, String> events = consumer(Topics.SETTLEMENT_EVENTS)) {
            kafka.send(Topics.PACKETS_INGESTED, ingested.packetHash(), Json.write(ingested))
                    .get(10, TimeUnit.SECONDS);

            await().atMost(Duration.ofSeconds(30))
                    .until(() -> payments.findById(instruction.paymentId()).isPresent());
            assertThat(payments.findById(instruction.paymentId()).orElseThrow().getStatus())
                    .isEqualTo(PaymentStatus.SETTLED);

            List<ConsumerRecord<String, String>> seen = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                events.poll(Duration.ofMillis(200)).forEach(seen::add);
                return seen.stream().anyMatch(r -> instruction.paymentId().equals(r.key()));
            });
            SettlementEvent event = seen.stream()
                    .filter(r -> instruction.paymentId().equals(r.key()))
                    .map(r -> Json.read(r.value(), SettlementEvent.class))
                    .findFirst().orElseThrow();
            assertThat(event.status()).isEqualTo("SETTLED");
            assertThat(event.payeeVpa()).isEqualTo(shop);
            assertThat(event.amountPaise()).isEqualTo(2_500);
        }
    }

    @Test
    void malformedMessageGoesToTheDeadLetterTopicWithoutBlockingThePartition() throws Exception {
        String marker = "not-json-" + UUID.randomUUID();
        try (Consumer<String, String> deadLetters = consumer(Topics.PACKETS_DLT)) {
            kafka.send(Topics.PACKETS_INGESTED, "poison", marker).get(10, TimeUnit.SECONDS);

            List<ConsumerRecord<String, String>> seen = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                deadLetters.poll(Duration.ofMillis(200)).forEach(seen::add);
                return seen.stream().anyMatch(r -> marker.equals(r.value()));
            });
        }

        // The partition keeps flowing after the poison message.
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        PaymentInstruction instruction = alice.instruction(shop, 1_000);
        IngestedPacket ingested = viaBridge(alice.seal(instruction), "bridge-kafka");
        kafka.send(Topics.PACKETS_INGESTED, ingested.packetHash(), Json.write(ingested)).get(10, TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> payments.findById(instruction.paymentId()).isPresent());
    }

    private Consumer<String, String> consumer(String topic) {
        Map<String, Object> props = KafkaTestUtils.consumerProps("test-" + UUID.randomUUID(), "false", broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(),
                new StringDeserializer()).createConsumer();
        consumer.subscribe(List.of(topic));
        return consumer;
    }
}
