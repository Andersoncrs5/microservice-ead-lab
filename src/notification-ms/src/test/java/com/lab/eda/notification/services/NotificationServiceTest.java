package com.lab.eda.notification.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.notification.entities.InboxEvent;
import com.lab.eda.notification.entities.Notification;
import com.lab.eda.notification.entities.enums.NotificationStatus;
import com.lab.eda.notification.repositories.InboxEventRepository;
import com.lab.eda.notification.repositories.NotificationRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationService")
class NotificationServiceTest {

    private static final String RECIPIENT = "customer@lab.test";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private InboxEventRepository inboxEventRepository;

    @Mock
    private EmailSenderClient emailSenderClient;

    private NotificationService service;

    @BeforeEach
    void setUp() {
        service = new NotificationService(
                notificationRepository, inboxEventRepository, emailSenderClient, registry, RECIPIENT);
    }

    @Test
    void tellsTheCustomerTheOrderWasConfirmed() {
        service.notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);

        verify(emailSenderClient)
                .sendEmail(
                        RECIPIENT,
                        "Order confirmed: " + orderId,
                        "Your order " + orderId + " has been confirmed and scheduled for delivery.");
        Notification notification = savedNotification();
        assertThat(notification)
                .extracting(
                        Notification::getOrderId,
                        Notification::getType,
                        Notification::getRecipient,
                        Notification::getStatus)
                .containsExactly(orderId, "OrderConfirmed", RECIPIENT, NotificationStatus.SENT);
        assertThat(notification.getSentAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
        assertRecordedInInbox("OrderConfirmed");
    }

    @Test
    void tellsTheCustomerWhyTheOrderWasCancelled() {
        service.notifyOrderOutcome(eventId, "OrderCancelled", orderId, "Out of stock");

        verify(emailSenderClient)
                .sendEmail(
                        RECIPIENT,
                        "Order cancelled: " + orderId,
                        "Your order " + orderId + " was cancelled. Reason: Out of stock");
        assertThat(savedNotification().getType()).isEqualTo("OrderCancelled");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void saysSoWhenACancellationHasNoReason(String reason) {
        service.notifyOrderOutcome(eventId, "OrderCancelled", orderId, reason);

        verify(emailSenderClient)
                .sendEmail(
                        RECIPIENT,
                        "Order cancelled: " + orderId,
                        "Your order " + orderId + " was cancelled. Reason: No reason provided.");
    }

    @Test
    void recordsAFailedNotificationWhenTheEmailCannotBeSent() {
        doThrow(new MailSendException("server down")).when(emailSenderClient).sendEmail(any(), any(), any());

        service.notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);

        assertThat(savedNotification())
                .extracting(Notification::getStatus, Notification::getSentAt)
                .containsExactly(NotificationStatus.FAILED, null);
        assertThat(registry.get("notifications")
                        .tags("event_type", "OrderConfirmed", "status", "FAILED")
                        .counter()
                        .count())
                .isOne();
        assertRecordedInInbox("OrderConfirmed");
    }

    @Test
    void doesNotEmailTwiceForTheSameEvent() {
        when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

        service.notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);

        verifyNoInteractions(emailSenderClient, notificationRepository);
        verify(inboxEventRepository, never()).save(any());
    }

    private Notification savedNotification() {
        ArgumentCaptor<Notification> notification = ArgumentCaptor.captor();
        verify(notificationRepository).save(notification.capture());
        return notification.getValue();
    }

    private void assertRecordedInInbox(String eventType) {
        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, eventType);
    }
}
