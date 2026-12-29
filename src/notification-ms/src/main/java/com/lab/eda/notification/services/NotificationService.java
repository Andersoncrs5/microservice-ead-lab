package com.lab.eda.notification.services;

import com.lab.eda.notification.entities.InboxEvent;
import com.lab.eda.notification.entities.Notification;
import com.lab.eda.notification.entities.enums.NotificationStatus;
import com.lab.eda.notification.repositories.InboxEventRepository;
import com.lab.eda.notification.repositories.NotificationRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notificationRepository;
    private final InboxEventRepository inboxEventRepository;
    private final EmailSenderClient emailSenderClient;
    private final MeterRegistry meterRegistry;
    private final String defaultRecipient;

    public NotificationService(
            NotificationRepository notificationRepository,
            InboxEventRepository inboxEventRepository,
            EmailSenderClient emailSenderClient,
            MeterRegistry meterRegistry,
            @Value("${notification.mail.default-recipient:customer@eda-lab.local}") String defaultRecipient) {
        this.notificationRepository = notificationRepository;
        this.inboxEventRepository = inboxEventRepository;
        this.emailSenderClient = emailSenderClient;
        this.meterRegistry = meterRegistry;
        this.defaultRecipient = defaultRecipient;
    }

    @Transactional
    public void notifyOrderOutcome(UUID eventId, String eventType, UUID orderId, String reason) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate notification event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        String subject = buildSubject(eventType, orderId);
        String body = buildBody(eventType, orderId, reason);

        Notification notification = new Notification();
        notification.setOrderId(orderId);
        notification.setType(eventType);
        notification.setRecipient(defaultRecipient);

        try {
            emailSenderClient.sendEmail(defaultRecipient, subject, body);
            notification.setStatus(NotificationStatus.SENT);
            notification.setSentAt(Instant.now());
        } catch (RuntimeException ex) {
            log.warn(
                    "Failed to send notification email for orderId={} type={}: {}",
                    orderId,
                    eventType,
                    ex.getMessage());
            notification.setStatus(NotificationStatus.FAILED);
        }

        notificationRepository.save(notification);
        Counter.builder("notifications")
                .description("Notifications by event and delivery status")
                .tag("event_type", eventType)
                .tag("status", notification.getStatus().name())
                .register(meterRegistry)
                .increment();
        recordInboxEvent(eventId, eventType);
    }

    private String buildSubject(String eventType, UUID orderId) {
        if ("OrderConfirmed".equalsIgnoreCase(eventType)) {
            return "Order confirmed: " + orderId;
        }
        return "Order cancelled: " + orderId;
    }

    private String buildBody(String eventType, UUID orderId, String reason) {
        if ("OrderConfirmed".equals(eventType)) {
            return "Your order " + orderId + " has been confirmed and scheduled for delivery.";
        }
        String suffix = (reason == null || reason.isBlank()) ? "No reason provided." : reason;
        return "Your order " + orderId + " was cancelled. Reason: " + suffix;
    }

    private void recordInboxEvent(UUID eventId, String eventType) {
        InboxEvent inboxEvent = new InboxEvent();
        inboxEvent.setEventId(eventId);
        inboxEvent.setEventType(eventType);
        inboxEvent.setProcessedAt(Instant.now());
        inboxEventRepository.save(inboxEvent);
    }
}
