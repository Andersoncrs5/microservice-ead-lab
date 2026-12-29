package com.lab.eda.delivery.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.delivery.entities.Delivery;
import com.lab.eda.delivery.entities.enums.DeliveryStatus;
import com.lab.eda.delivery.events.DeliveryFailedEvent;
import com.lab.eda.delivery.events.DeliveryScheduledEvent;
import com.lab.eda.delivery.repositories.DeliveryRepository;
import com.lab.eda.delivery.repositories.InboxEventRepository;
import com.lab.eda.delivery.support.KafkaProbe;
import com.lab.eda.delivery.support.ServiceIntegration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Delivery scheduling from payment-events to delivery-events")
class DeliverySagaIntegrationTest {

    private static final String PAYMENTS = "payment-events";
    private static final String DELIVERIES = "delivery-events";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final UUID orderId = UUID.randomUUID();

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private DeliveryRepository deliveryRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void schedulesTheDeliveryOfAPaidOrder() {
        UUID eventId = UUID.randomUUID();

        sendPaymentApproved(eventId, ", \"address\": \"Rua das Flores, 100\"");

        ConsumerRecord<String, String> published = kafka.awaitEvent(DELIVERIES, orderId, "DeliveryScheduled");
        Delivery delivery = storedDelivery();
        assertThat(delivery)
                .extracting(Delivery::getStatus, Delivery::getAddress)
                .containsExactly(DeliveryStatus.SCHEDULED, "Rua das Flores, 100");
        assertThat(objectMapper.readValue(published.value(), DeliveryScheduledEvent.class))
                .extracting(
                        DeliveryScheduledEvent::orderId,
                        DeliveryScheduledEvent::deliveryId,
                        DeliveryScheduledEvent::address)
                .containsExactly(orderId, delivery.getId(), "Rua das Flores, 100");
        assertThat(KafkaProbe.header(published, "traceparent")).isEqualTo(TRACEPARENT);
        assertThat(inboxEventRepository.existsByEventId(eventId)).isTrue();
    }

    @Test
    void usesTheDefaultAddressForTheEventPaymentMsSendsToday() {
        sendPaymentApproved(UUID.randomUUID(), ", \"paymentId\": \"" + UUID.randomUUID() + "\", \"amount\": 10.00");

        kafka.awaitEvent(DELIVERIES, orderId, "DeliveryScheduled");
        assertThat(storedDelivery().getAddress()).isEqualTo("Default Lab Address, 100");
    }

    @Test
    void announcesAFailureWhenTheCarrierCannotDeliver() {
        sendPaymentApproved(UUID.randomUUID(), ", \"address\": \"Unreachable island\"");

        ConsumerRecord<String, String> published = kafka.awaitEvent(DELIVERIES, orderId, "DeliveryFailed");
        assertThat(objectMapper
                        .readValue(published.value(), DeliveryFailedEvent.class)
                        .reason())
                .isEqualTo("Carrier cannot deliver to address 'Unreachable island' for order " + orderId);
        assertThat(storedDelivery().getStatus()).isEqualTo(DeliveryStatus.FAILED);
    }

    @Test
    void aRedeliveredEventSchedulesOnlyOnce() {
        UUID eventId = UUID.randomUUID();

        sendPaymentApproved(eventId, "");
        int partition = sendPaymentApproved(eventId, "");
        awaitPartitionProcessed(partition);

        assertThat(kafka.eventsFor(DELIVERIES, orderId)).hasSize(1);
    }

    @Test
    void aMalformedEventBecomesADeadLetterAndDoesNotBlockTheNextOnes() {
        int partition = kafka.send(PAYMENTS, orderId, UUID.randomUUID(), "PaymentApproved", TRACEPARENT, "not json");

        awaitPartitionProcessed(partition);
        ConsumerRecord<String, String> deadLetter = kafka.awaitEvent("dead-letters", orderId, "PaymentApproved");
        assertThat(deadLetter.value()).isEqualTo("not json");
        assertThat(KafkaProbe.header(deadLetter, "kafka_dlt-original-topic")).isEqualTo(PAYMENTS);
        assertThat(KafkaProbe.header(deadLetter, "deadLetterError")).isNotBlank();
    }

    /** Sends one more event to the partition and waits for its answer: everything before it was consumed. */
    private void awaitPartitionProcessed(int partition) {
        UUID marker = UUID.randomUUID();
        kafka.send(PAYMENTS, partition, marker, UUID.randomUUID(), "PaymentApproved", TRACEPARENT, payload(marker, ""));
        assertThat(kafka.awaitEvent(DELIVERIES, marker, "DeliveryScheduled")).isNotNull();
    }

    private int sendPaymentApproved(UUID eventId, String extraFields) {
        return kafka.send(PAYMENTS, orderId, eventId, "PaymentApproved", TRACEPARENT, payload(orderId, extraFields));
    }

    private Delivery storedDelivery() {
        return deliveryRepository.findByOrderId(orderId).orElseThrow();
    }

    private static String payload(UUID orderId, String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
