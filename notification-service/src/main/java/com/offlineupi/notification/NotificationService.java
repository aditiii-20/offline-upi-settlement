package com.offlineupi.notification;

import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.SettlementEvent;
import com.offlineupi.common.model.Topics;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Turns settlement events into one message for the payer and one for the payee, exactly once each. */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;

    public NotificationService(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @KafkaListener(topics = Topics.SETTLEMENT_EVENTS)
    @Transactional
    public void onSettlementEvent(String message) {
        SettlementEvent event = Json.read(message, SettlementEvent.class);
        String amount = rupees(event.amountPaise());
        if (event.settled()) {
            notify(event, event.payerVpa(), "PAYMENT_SENT",
                    "Paid " + amount + " to " + event.payeeVpa() + ". Your offline payment has settled.");
            notify(event, event.payeeVpa(), "PAYMENT_RECEIVED",
                    "Received " + amount + " from " + event.payerVpa() + " (offline payment, now settled).");
        } else {
            notify(event, event.payerVpa(), "PAYMENT_FAILED",
                    "Your offline payment of " + amount + " to " + event.payeeVpa() + " was not settled: "
                            + event.reason() + ".");
            notify(event, event.payeeVpa(), "PAYMENT_NOT_SETTLED",
                    "An offline payment of " + amount + " from " + event.payerVpa() + " could not be settled ("
                            + event.reason() + "). Please collect it again.");
        }
    }

    private void notify(SettlementEvent event, String recipient, String kind, String text) {
        if (notifications.existsByEventIdAndRecipientVpa(event.eventId(), recipient)) {
            log.debug("Event {} already delivered to {}", event.eventId(), recipient);
            return;
        }
        notifications.save(new Notification(event.eventId(), recipient, event.paymentId(), kind, event.amountPaise(),
                text, Instant.ofEpochMilli(event.occurredAtEpochMs())));
    }

    static String rupees(long paise) {
        return String.format("Rs %d.%02d", paise / 100, paise % 100);
    }
}
