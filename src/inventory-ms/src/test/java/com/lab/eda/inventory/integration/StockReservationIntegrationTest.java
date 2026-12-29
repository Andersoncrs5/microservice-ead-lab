package com.lab.eda.inventory.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.Product;
import com.lab.eda.inventory.entities.StockReservation;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.entities.enums.ReservationStatus;
import com.lab.eda.inventory.events.OrderCreatedEvent;
import com.lab.eda.inventory.events.StockRejectedEvent;
import com.lab.eda.inventory.events.StockReservedEvent;
import com.lab.eda.inventory.repositories.InboxEventRepository;
import com.lab.eda.inventory.repositories.OutboxEventRepository;
import com.lab.eda.inventory.repositories.ProductRepository;
import com.lab.eda.inventory.repositories.StockReservationRepository;
import com.lab.eda.inventory.services.InventoryService;
import com.lab.eda.inventory.support.KafkaProbe;
import com.lab.eda.inventory.support.ServiceIntegration;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Stock reservation from order-events to inventory-events")
class StockReservationIntegrationTest {

    private static final String ORDERS = "order-events";
    private static final String INVENTORY = "inventory-events";
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private StockReservationRepository reservationRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void reservesStockAndPublishesStockReserved() {
        Product product = savedProduct(10);
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        sendOrderCreated(eventId, order(orderId, item(product, 4)));

        ConsumerRecord<String, String> published = kafka.awaitEvent(INVENTORY, orderId, "StockReserved");
        StockReservedEvent event = objectMapper.readValue(published.value(), StockReservedEvent.class);
        assertThat(event.orderId()).isEqualTo(orderId);
        assertThat(event.total()).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(event.items()).containsExactly(new StockReservedEvent.ReservedItem(product.getId(), 4));
        assertThat(KafkaProbe.header(published, "traceparent")).isEqualTo(TRACEPARENT);

        assertStock(product, 6, 4);
        assertThat(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED))
                .extracting(StockReservation::getProductId, StockReservation::getQuantity)
                .containsExactly(tuple(product.getId(), 4));
        assertThat(inboxEventRepository.existsByEventId(eventId)).isTrue();

        UUID outboxId = UUID.fromString(KafkaProbe.header(published, "eventId"));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outboxEventRepository.findById(outboxId))
                        .get()
                        .satisfies(outbox -> assertThat(outbox.getSentAt()).isNotNull())
                        .extracting(OutboxEvent::getStatus)
                        .isEqualTo(OutboxStatus.SENT));
    }

    @Test
    void rejectsTheWholeOrderAndGivesBackPartialReservations() {
        Product available = savedProduct(10);
        Product shortOnStock = savedProduct(1);
        UUID orderId = UUID.randomUUID();

        sendOrderCreated(UUID.randomUUID(), order(orderId, item(available, 3), item(shortOnStock, 2)));

        ConsumerRecord<String, String> published = kafka.awaitEvent(INVENTORY, orderId, "StockRejected");
        assertThat(objectMapper
                        .readValue(published.value(), StockRejectedEvent.class)
                        .reason())
                .isEqualTo("Insufficient stock for product: " + shortOnStock.getId());
        assertStock(available, 10, 0);
        assertStock(shortOnStock, 1, 0);
        assertThat(reservationRepository.findByOrderId(orderId))
                .extracting(StockReservation::getStatus)
                .containsExactly(ReservationStatus.RELEASED);
    }

    @Test
    void rejectsAnUnknownProduct() {
        UUID orderId = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();

        sendOrderCreated(UUID.randomUUID(), order(orderId, new OrderCreatedEvent.Item(unknown, 1, BigDecimal.TEN)));

        ConsumerRecord<String, String> published = kafka.awaitEvent(INVENTORY, orderId, "StockRejected");
        assertThat(objectMapper
                        .readValue(published.value(), StockRejectedEvent.class)
                        .reason())
                .isEqualTo("Product not found: " + unknown);
    }

    @Test
    void givesBackTheStockWhenTheOrderIsCancelled() {
        Product product = savedProduct(10);
        UUID orderId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        sendOrderCreated(UUID.randomUUID(), order(orderId, item(product, 4)));
        kafka.awaitEvent(INVENTORY, orderId, "StockReserved");
        assertStock(product, 6, 4);

        sendOrderCancelled(cancellationId, orderId);
        int partition = sendOrderCancelled(cancellationId, orderId);
        awaitPartitionProcessed(partition);

        assertStock(product, 10, 0);
        assertThat(reservationRepository.findByOrderId(orderId))
                .extracting(StockReservation::getStatus)
                .containsExactly(ReservationStatus.RELEASED);
    }

    private int sendOrderCancelled(UUID eventId, UUID orderId) {
        return kafka.send(
                ORDERS,
                orderId,
                eventId,
                "OrderCancelled",
                TRACEPARENT,
                "{\"orderId\": \"" + orderId + "\", \"reason\": \"Payment refused\"}");
    }

    @Test
    void aRedeliveredEventReservesOnlyOnce() {
        Product product = savedProduct(10);
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        OrderCreatedEvent order = order(orderId, item(product, 2));

        sendOrderCreated(eventId, order);
        int partition = sendOrderCreated(eventId, order);
        awaitPartitionProcessed(partition);

        assertStock(product, 8, 2);
        assertThat(reservationRepository.findByOrderId(orderId)).hasSize(1);
        assertThat(kafka.eventsFor(INVENTORY, orderId)).hasSize(1);
    }

    @Test
    void aMalformedEventBecomesADeadLetterAndDoesNotBlockTheNextOnes() {
        UUID orderId = UUID.randomUUID();
        int partition = kafka.send(ORDERS, orderId, UUID.randomUUID(), "OrderCreated", TRACEPARENT, "not json");

        awaitPartitionProcessed(partition);
        ConsumerRecord<String, String> deadLetter = kafka.awaitEvent("dead-letters", orderId, "OrderCreated");
        assertThat(deadLetter.value()).isEqualTo("not json");
        assertThat(KafkaProbe.header(deadLetter, "kafka_dlt-original-topic")).isEqualTo(ORDERS);
        assertThat(KafkaProbe.header(deadLetter, "deadLetterError")).isNotBlank();
    }

    @Test
    void concurrentOrdersNeverSellTheSameUnitTwice() throws Exception {
        Product lastUnit = savedProduct(1);
        OrderCreatedEvent first = order(UUID.randomUUID(), item(lastUnit, 1));
        OrderCreatedEvent second = order(UUID.randomUUID(), item(lastUnit, 1));
        CyclicBarrier start = new CyclicBarrier(2);

        CompletableFuture.allOf(reserveAsync(start, first), reserveAsync(start, second))
                .get(30, TimeUnit.SECONDS);

        assertStock(lastUnit, 0, 1);
        assertThat(List.of(first, second))
                .flatExtracting(order ->
                        reservationRepository.findByOrderIdAndStatus(order.orderId(), ReservationStatus.RESERVED))
                .hasSize(1);
    }

    private CompletableFuture<Void> reserveAsync(CyclicBarrier start, OrderCreatedEvent order) {
        return CompletableFuture.runAsync(() -> {
            try {
                start.await(10, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            inventoryService.handleOrderCreated(UUID.randomUUID(), "OrderCreated", TRACEPARENT, order);
        });
    }

    /** Sends one more order to the partition and waits for its answer: everything before it was consumed. */
    private void awaitPartitionProcessed(int partition) {
        UUID marker = UUID.randomUUID();
        OrderCreatedEvent order = order(marker, item(savedProduct(1), 1));
        kafka.send(
                ORDERS,
                partition,
                marker,
                UUID.randomUUID(),
                "OrderCreated",
                TRACEPARENT,
                objectMapper.writeValueAsString(order));
        assertThat(kafka.awaitEvent(INVENTORY, marker, "StockReserved")).isNotNull();
    }

    private int sendOrderCreated(UUID eventId, OrderCreatedEvent order) {
        return kafka.send(
                ORDERS, order.orderId(), eventId, "OrderCreated", TRACEPARENT, objectMapper.writeValueAsString(order));
    }

    private void assertStock(Product product, int available, int reserved) {
        assertThat(productRepository.findById(product.getId()))
                .get()
                .extracting(Product::getAvailableQty, Product::getReservedQty)
                .containsExactly(available, reserved);
    }

    private Product savedProduct(int available) {
        Product product = new Product();
        product.setName("Keyboard");
        product.setAvailableQty(available);
        return productRepository.save(product);
    }

    private static OrderCreatedEvent order(UUID orderId, OrderCreatedEvent.Item... items) {
        return new OrderCreatedEvent(orderId, UUID.randomUUID(), BigDecimal.TEN, List.of(items), Instant.now());
    }

    private static OrderCreatedEvent.Item item(Product product, int quantity) {
        return new OrderCreatedEvent.Item(product.getId(), quantity, BigDecimal.TEN);
    }
}
