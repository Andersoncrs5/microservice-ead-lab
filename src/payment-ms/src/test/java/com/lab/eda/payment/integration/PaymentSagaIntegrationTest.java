package com.lab.eda.payment.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.lab.eda.payment.entities.Payment;
import com.lab.eda.payment.entities.enums.PaymentStatus;
import com.lab.eda.payment.events.PaymentApprovedEvent;
import com.lab.eda.payment.events.PaymentRefundedEvent;
import com.lab.eda.payment.events.PaymentRefusedEvent;
import com.lab.eda.payment.repositories.InboxEventRepository;
import com.lab.eda.payment.repositories.PaymentRepository;
import com.lab.eda.payment.support.KafkaProbe;
import com.lab.eda.payment.support.ServiceIntegration;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Payment saga from inventory/delivery-events to payment-events")
class PaymentSagaIntegrationTest {

    private static final String INVENTORY = "inventory-events";
    private static final String DELIVERY = "delivery-events";
    private static final String PAYMENTS = "payment-events";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final UUID orderId = UUID.randomUUID();

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void approvesThePaymentWhenStockIsReserved() {
        UUID eventId = UUID.randomUUID();

        sendStockReserved(eventId, "250.00");

        ConsumerRecord<String, String> published = kafka.awaitEvent(PAYMENTS, orderId, "PaymentApproved");
        Payment payment = storedPayment();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(payment.getAmount()).isEqualByComparingTo("250.00");
        PaymentApprovedEvent event = objectMapper.readValue(published.value(), PaymentApprovedEvent.class);
        assertThat(event)
                .extracting(PaymentApprovedEvent::orderId, PaymentApprovedEvent::paymentId)
                .containsExactly(orderId, payment.getId());
        assertThat(event.amount()).isEqualByComparingTo("250.00");
        assertThat(KafkaProbe.header(published, "traceparent")).isEqualTo(TRACEPARENT);
        assertThat(inboxEventRepository.existsByEventId(eventId)).isTrue();
    }

    @Test
    void refusesAPaymentAboveTheGatewayLimit() {
        sendStockReserved(UUID.randomUUID(), "10000.01");

        ConsumerRecord<String, String> published = kafka.awaitEvent(PAYMENTS, orderId, "PaymentRefused");
        assertThat(objectMapper
                        .readValue(published.value(), PaymentRefusedEvent.class)
                        .reason())
                .isEqualTo("Amount exceeds gateway limit for order " + orderId);
        assertThat(storedPayment().getStatus()).isEqualTo(PaymentStatus.REFUSED);
    }

    @Test
    void refusesAnEventWithoutTheTotalOfTheOrder() {
        kafka.send(
                INVENTORY,
                orderId,
                UUID.randomUUID(),
                "StockReserved",
                TRACEPARENT,
                "{\"orderId\": \"" + orderId + "\", \"items\": []}");

        ConsumerRecord<String, String> published = kafka.awaitEvent(PAYMENTS, orderId, "PaymentRefused");
        assertThat(objectMapper
                        .readValue(published.value(), PaymentRefusedEvent.class)
                        .reason())
                .isEqualTo("The event has no amount to charge");
        assertThat(paymentRepository.findByOrderId(orderId)).isEmpty();
    }

    @Test
    void refundsThePaymentWhenTheDeliveryFails() {
        sendStockReserved(UUID.randomUUID(), "80.00");
        kafka.awaitEvent(PAYMENTS, orderId, "PaymentApproved");

        sendDeliveryFailed(UUID.randomUUID());

        ConsumerRecord<String, String> published = kafka.awaitEvent(PAYMENTS, orderId, "PaymentRefunded");
        assertThat(objectMapper
                        .readValue(published.value(), PaymentRefundedEvent.class)
                        .amount())
                .isEqualByComparingTo("80.00");
        assertThat(storedPayment().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void aFailedDeliveryWithoutAPaymentPublishesNothing() {
        UUID eventId = UUID.randomUUID();

        sendDeliveryFailed(eventId);

        await().atMost(Duration.ofSeconds(30)).until(() -> inboxEventRepository.existsByEventId(eventId));
        assertThat(paymentRepository.findByOrderId(orderId)).isEmpty();
        assertThat(kafka.eventsFor(PAYMENTS, orderId)).isEmpty();
    }

    @Test
    void aRedeliveredEventChargesOnlyOnce() {
        UUID eventId = UUID.randomUUID();

        sendStockReserved(eventId, "50.00");
        int partition = sendStockReserved(eventId, "50.00");
        awaitPartitionProcessed(partition);

        assertThat(kafka.eventsFor(PAYMENTS, orderId)).hasSize(1);
    }

    @Test
    void aMalformedEventBecomesADeadLetterAndDoesNotBlockTheNextOnes() {
        int partition = kafka.send(INVENTORY, orderId, UUID.randomUUID(), "StockReserved", TRACEPARENT, "not json");

        awaitPartitionProcessed(partition);
        ConsumerRecord<String, String> deadLetter = kafka.awaitEvent("dead-letters", orderId, "StockReserved");
        assertThat(deadLetter.value()).isEqualTo("not json");
        assertThat(KafkaProbe.header(deadLetter, "kafka_dlt-original-topic")).isEqualTo(INVENTORY);
        assertThat(KafkaProbe.header(deadLetter, "deadLetterError")).isNotBlank();
    }

    /** Sends one more event to the partition and waits for its answer: everything before it was consumed. */
    private void awaitPartitionProcessed(int partition) {
        UUID marker = UUID.randomUUID();
        kafka.send(
                INVENTORY,
                partition,
                marker,
                UUID.randomUUID(),
                "StockReserved",
                TRACEPARENT,
                stockReserved(marker, "1.00"));
        assertThat(kafka.awaitEvent(PAYMENTS, marker, "PaymentApproved")).isNotNull();
    }

    private int sendStockReserved(UUID eventId, String amount) {
        return kafka.send(INVENTORY, orderId, eventId, "StockReserved", TRACEPARENT, stockReserved(orderId, amount));
    }

    private void sendDeliveryFailed(UUID eventId) {
        kafka.send(DELIVERY, orderId, eventId, "DeliveryFailed", TRACEPARENT, "{\"orderId\": \"" + orderId + "\"}");
    }

    private Payment storedPayment() {
        return paymentRepository.findByOrderId(orderId).orElseThrow();
    }

    private static String stockReserved(UUID orderId, String amount) {
        return "{\"orderId\": \"" + orderId + "\", \"items\": [], \"total\": " + amount + "}";
    }
}
