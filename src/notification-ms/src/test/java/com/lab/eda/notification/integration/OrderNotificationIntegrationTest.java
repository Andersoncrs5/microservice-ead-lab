package com.lab.eda.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.lab.eda.notification.entities.Notification;
import com.lab.eda.notification.entities.enums.NotificationStatus;
import com.lab.eda.notification.repositories.InboxEventRepository;
import com.lab.eda.notification.repositories.NotificationRepository;
import com.lab.eda.notification.support.KafkaProbe;
import com.lab.eda.notification.support.Mailbox;
import com.lab.eda.notification.support.Mailbox.Email;
import com.lab.eda.notification.support.ServiceIntegration;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ServiceIntegration
@DisplayName("Notifications from order-events to the customer's mailbox")
class OrderNotificationIntegrationTest {

    private static final String ORDERS = "order-events";
    private static final String SENDER = "no-reply@eda-lab.local";
    private static final String CUSTOMER = "customer@eda-lab.local";

    private final UUID orderId = UUID.randomUUID();

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private Mailbox mailbox;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Test
    void emailsTheCustomerWhenTheOrderIsConfirmed() {
        send(UUID.randomUUID(), "OrderConfirmed", payload(orderId, ""));

        awaitNotification(orderId);
        assertThat(mailbox.emailsAbout(orderId))
                .containsExactly(new Email(
                        SENDER,
                        CUSTOMER,
                        "Order confirmed: " + orderId,
                        "Your order " + orderId + " has been confirmed and scheduled for delivery."));
        assertThat(notificationRepository.findByOrderId(orderId))
                .extracting(Notification::getType, Notification::getRecipient, Notification::getStatus)
                .containsExactly(tuple("OrderConfirmed", CUSTOMER, NotificationStatus.SENT));
    }

    @Test
    void emailsTheReasonWhenTheOrderIsCancelled() {
        send(UUID.randomUUID(), "OrderCancelled", payload(orderId, ", \"reason\": \"Out of stock\""));

        awaitNotification(orderId);
        assertThat(mailbox.emailsAbout(orderId))
                .containsExactly(new Email(
                        SENDER,
                        CUSTOMER,
                        "Order cancelled: " + orderId,
                        "Your order " + orderId + " was cancelled. Reason: Out of stock"));
    }

    @Test
    void aRedeliveredEventSendsOnlyOneEmail() {
        UUID eventId = UUID.randomUUID();

        send(eventId, "OrderConfirmed", payload(orderId, ""));
        int partition = send(eventId, "OrderConfirmed", payload(orderId, ""));
        awaitPartitionProcessed(partition);

        assertThat(mailbox.emailsAbout(orderId)).hasSize(1);
        assertThat(notificationRepository.findByOrderId(orderId)).hasSize(1);
    }

    @Test
    void sendsNothingWhenTheOrderIsOnlyCreated() {
        UUID eventId = UUID.randomUUID();

        int partition = send(eventId, "OrderCreated", payload(orderId, ""));
        awaitPartitionProcessed(partition);

        assertThat(mailbox.emailsAbout(orderId)).isEmpty();
        assertThat(inboxEventRepository.existsByEventId(eventId)).isFalse();
    }

    @Test
    void aMalformedEventBecomesADeadLetterAndDoesNotBlockTheNextOnes() {
        int partition = send(UUID.randomUUID(), "OrderConfirmed", "not json");

        awaitPartitionProcessed(partition);
        ConsumerRecord<String, String> deadLetter = kafka.awaitEvent("dead-letters", orderId, "OrderConfirmed");
        assertThat(deadLetter.value()).isEqualTo("not json");
        assertThat(KafkaProbe.header(deadLetter, "kafka_dlt-original-topic")).isEqualTo(ORDERS);
        assertThat(KafkaProbe.header(deadLetter, "deadLetterError")).isNotBlank();
    }

    /** Sends one more event to the partition and waits for its result: everything before it was consumed. */
    private void awaitPartitionProcessed(int partition) {
        UUID marker = UUID.randomUUID();
        kafka.send(ORDERS, partition, marker, UUID.randomUUID(), "OrderConfirmed", null, payload(marker, ""));
        awaitNotification(marker);
    }

    private int send(UUID eventId, String eventType, String payload) {
        return kafka.send(ORDERS, orderId, eventId, eventType, null, payload);
    }

    private void awaitNotification(UUID orderId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(notificationRepository.findByOrderId(orderId))
                        .isNotEmpty());
    }

    private static String payload(UUID orderId, String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
