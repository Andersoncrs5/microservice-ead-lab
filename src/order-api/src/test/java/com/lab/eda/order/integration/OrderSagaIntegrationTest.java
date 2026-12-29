package com.lab.eda.order.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.order.dto.request.CreateOrderRequest;
import com.lab.eda.order.dto.request.OrderItemRequest;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.events.OrderCancelledEvent;
import com.lab.eda.order.events.OrderConfirmedEvent;
import com.lab.eda.order.repositories.InboxEventRepository;
import com.lab.eda.order.repositories.OrderRepository;
import com.lab.eda.order.services.OrderService;
import com.lab.eda.order.support.KafkaProbe;
import com.lab.eda.order.support.ServiceIntegration;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Order saga results from the other services")
class OrderSagaIntegrationTest {

    private static final String ORDERS = "order-events";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final UUID customerId = UUID.randomUUID();

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void confirmsTheOrderWhenTheDeliveryIsScheduled() {
        UUID orderId = createOrder();
        UUID eventId = UUID.randomUUID();

        kafka.send("delivery-events", orderId, eventId, "DeliveryScheduled", TRACEPARENT, payload(orderId, ""));

        ConsumerRecord<String, String> published = kafka.awaitEvent(ORDERS, orderId, "OrderConfirmed");
        assertThat(objectMapper.readValue(published.value(), OrderConfirmedEvent.class))
                .extracting(OrderConfirmedEvent::orderId, OrderConfirmedEvent::customerId)
                .containsExactly(orderId, customerId);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(inboxEventRepository.existsByEventId(eventId)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"inventory-events, StockRejected", "payment-events, PaymentRefused", "delivery-events, DeliveryFailed"})
    void cancelsTheOrderWhenAnyStepFails(String topic, String eventType) {
        UUID orderId = createOrder();

        kafka.send(
                topic,
                orderId,
                UUID.randomUUID(),
                eventType,
                TRACEPARENT,
                payload(orderId, ", \"reason\": \"It failed\""));

        ConsumerRecord<String, String> published = kafka.awaitEvent(ORDERS, orderId, "OrderCancelled");
        assertThat(objectMapper.readValue(published.value(), OrderCancelledEvent.class))
                .extracting(OrderCancelledEvent::customerId, OrderCancelledEvent::reason)
                .containsExactly(customerId, "It failed");
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void intermediateEventsLeaveTheOrderPending() {
        UUID orderId = createOrder();

        int partition = kafka.send(
                "delivery-events", orderId, UUID.randomUUID(), "SomethingElse", TRACEPARENT, payload(orderId, ""));
        awaitPartitionProcessed(partition);

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void aRedeliveredResultIsAnnouncedOnlyOnce() {
        UUID orderId = createOrder();
        UUID eventId = UUID.randomUUID();

        kafka.send("delivery-events", orderId, eventId, "DeliveryScheduled", TRACEPARENT, payload(orderId, ""));
        int partition =
                kafka.send("delivery-events", orderId, eventId, "DeliveryScheduled", TRACEPARENT, payload(orderId, ""));
        awaitPartitionProcessed(partition);

        assertThat(kafka.eventsFor(ORDERS, orderId))
                .extracting(event -> KafkaProbe.header(event, "eventType"))
                .containsExactly("OrderCreated", "OrderConfirmed");
    }

    @Test
    void aMalformedEventDoesNotBlockTheNextOnes() {
        int partition = kafka.send(
                "delivery-events", UUID.randomUUID(), UUID.randomUUID(), "DeliveryScheduled", TRACEPARENT, "not json");

        awaitPartitionProcessed(partition);
    }

    /** Confirms another order through the same partition: everything sent before it was consumed. */
    private void awaitPartitionProcessed(int partition) {
        UUID marker = createOrder();
        kafka.send(
                "delivery-events",
                partition,
                marker,
                UUID.randomUUID(),
                "DeliveryScheduled",
                TRACEPARENT,
                payload(marker, ""));
        assertThat(kafka.awaitEvent(ORDERS, marker, "OrderConfirmed")).isNotNull();
    }

    private UUID createOrder() {
        return orderService
                .createOrder(new CreateOrderRequest(
                        customerId, List.of(new OrderItemRequest(UUID.randomUUID(), 1, BigDecimal.TEN))))
                .id();
    }

    private OrderStatus statusOf(UUID orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }

    private static String payload(UUID orderId, String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
