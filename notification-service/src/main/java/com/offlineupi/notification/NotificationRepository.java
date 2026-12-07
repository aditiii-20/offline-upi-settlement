package com.offlineupi.notification;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    boolean existsByEventIdAndRecipientVpa(String eventId, String recipientVpa);

    List<Notification> findTop50ByRecipientVpaOrderByCreatedAtDesc(String recipientVpa);
}
