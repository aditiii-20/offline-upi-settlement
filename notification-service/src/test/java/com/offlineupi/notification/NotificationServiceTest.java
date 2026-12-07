package com.offlineupi.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.SettlementEvent;
import com.offlineupi.common.model.Topics;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:notifications;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "management.tracing.enabled=false"})
@EmbeddedKafka(partitions = 1, topics = Topics.SETTLEMENT_EVENTS)
class NotificationServiceTest {

    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private NotificationRepository notifications;

    @Test
    void settledEventNotifiesPayerAndPayeeOnceEvenWhenDeliveredTwice() throws Exception {
        String payer = "alice-" + UUID.randomUUID().toString().substring(0, 6) + "@upi";
        String payee = "shop-" + UUID.randomUUID().toString().substring(0, 6) + "@upi";
        SettlementEvent event = new SettlementEvent(UUID.randomUUID().toString(), "pay-1", payer, payee, 45_050,
                "SETTLED", null, System.currentTimeMillis());

        kafka.send(Topics.SETTLEMENT_EVENTS, event.paymentId(), Json.write(event)).get(10, TimeUnit.SECONDS);
        kafka.send(Topics.SETTLEMENT_EVENTS, event.paymentId(), Json.write(event)).get(10, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(30)).until(() ->
                !notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(payee).isEmpty());
        // give the duplicate delivery time to be processed (and ignored)
        Thread.sleep(1_000);

        List<Notification> forPayer = notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(payer);
        List<Notification> forPayee = notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(payee);
        assertThat(forPayer).singleElement().extracting(Notification::getKind).isEqualTo("PAYMENT_SENT");
        assertThat(forPayee).singleElement().extracting(Notification::getMessage)
                .asString().contains("Rs 450.50").contains(payer);
    }

    @Test
    void rejectedEventTellsThePayeeToCollectAgain() throws Exception {
        String payee = "stall-" + UUID.randomUUID().toString().substring(0, 6) + "@upi";
        SettlementEvent event = new SettlementEvent(UUID.randomUUID().toString(), "pay-2", "mallory@upi", payee,
                40_000, "REJECTED", "DOUBLE_SPEND", System.currentTimeMillis());

        kafka.send(Topics.SETTLEMENT_EVENTS, event.paymentId(), Json.write(event)).get(10, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(30)).until(() ->
                !notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(payee).isEmpty());
        assertThat(notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(payee)).singleElement()
                .extracting(Notification::getMessage).asString()
                .contains("DOUBLE_SPEND").contains("collect it again");
    }
}
