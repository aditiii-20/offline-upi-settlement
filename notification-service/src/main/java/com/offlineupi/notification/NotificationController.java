package com.offlineupi.notification;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class NotificationController {

    private final NotificationRepository notifications;

    NotificationController(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    record NotificationView(String paymentId, String kind, long amountPaise, String message, Instant createdAt) {
    }

    @GetMapping("/api/v1/notifications")
    List<NotificationView> forRecipient(@RequestParam String vpa) {
        return notifications.findTop50ByRecipientVpaOrderByCreatedAtDesc(vpa).stream()
                .map(n -> new NotificationView(n.getPaymentId(), n.getKind(), n.getAmountPaise(), n.getMessage(),
                        n.getCreatedAt()))
                .toList();
    }
}
