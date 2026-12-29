package com.lab.eda.inventory.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.inventory.entities.InboxEvent;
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
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("InventoryService handling OrderCreated")
class InventoryServiceTest {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private static final BigDecimal ORDER_TOTAL = new BigDecimal("349.90");

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final List<StockReservation> reservations = new ArrayList<>();

    @Mock
    private ProductRepository productRepository;

    @Mock
    private StockReservationRepository reservationRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private InboxEventRepository inboxEventRepository;

    private InventoryService service;

    @BeforeEach
    void setUp() {
        service = new InventoryService(
                productRepository, reservationRepository, outboxEventRepository, inboxEventRepository, objectMapper);
        lenient().when(reservationRepository.save(any())).thenAnswer(call -> {
            StockReservation reservation = call.getArgument(0);
            if (!reservations.contains(reservation)) {
                reservations.add(reservation);
            }
            return reservation;
        });
    }

    @Test
    void reservesEveryItemOfTheOrder() {
        Product keyboard = product(10);
        Product mouse = product(5);

        handle(item(keyboard, 2), item(mouse, 5));

        assertThat(List.of(keyboard, mouse))
                .extracting(Product::getAvailableQty, Product::getReservedQty)
                .containsExactly(tuple(8, 2), tuple(0, 5));
        assertThat(reservations)
                .extracting(
                        StockReservation::getOrderId,
                        StockReservation::getProductId,
                        StockReservation::getQuantity,
                        StockReservation::getStatus)
                .containsExactly(
                        tuple(orderId, keyboard.getId(), 2, ReservationStatus.RESERVED),
                        tuple(orderId, mouse.getId(), 5, ReservationStatus.RESERVED));
    }

    @Test
    void announcesTheReservedStock() {
        Product product = product(10);

        handle(item(product, 4));

        OutboxEvent outbox = savedOutboxEvent();
        assertThat(outbox)
                .extracting(
                        OutboxEvent::getAggregateType,
                        OutboxEvent::getAggregateId,
                        OutboxEvent::getEventType,
                        OutboxEvent::getTraceparent,
                        OutboxEvent::getStatus)
                .containsExactly("Inventory", orderId, "StockReserved", TRACEPARENT, OutboxStatus.PENDING);
        StockReservedEvent event = objectMapper.readValue(outbox.getPayload(), StockReservedEvent.class);
        assertThat(event.orderId()).isEqualTo(orderId);
        assertThat(event.total()).as("amount payment-ms has to charge").isEqualByComparingTo(ORDER_TOTAL);
        assertThat(event.items()).containsExactly(new StockReservedEvent.ReservedItem(product.getId(), 4));
        assertThat(event.occurredAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
    }

    @Test
    void rejectsTheOrderWhenStockIsShort() {
        Product product = product(1);

        handle(item(product, 2));

        assertRejected("Insufficient stock for product: " + product.getId());
        assertThat(product.getAvailableQty()).isOne();
        assertThat(reservations).isEmpty();
    }

    @Test
    void rejectsTheOrderWhenAProductDoesNotExist() {
        UUID unknown = UUID.randomUUID();
        when(productRepository.findById(unknown)).thenReturn(Optional.empty());

        handle(new OrderCreatedEvent.Item(unknown, 1, BigDecimal.TEN));

        assertRejected("Product not found: " + unknown);
        assertThat(reservations).isEmpty();
    }

    @Test
    void releasesWhatWasAlreadyReservedWhenALaterItemFails() {
        Product available = product(10);
        Product shortOnStock = product(0);

        handle(item(available, 3), item(shortOnStock, 1));

        assertRejected("Insufficient stock for product: " + shortOnStock.getId());
        assertThat(available)
                .extracting(Product::getAvailableQty, Product::getReservedQty)
                .containsExactly(10, 0);
        assertThat(reservations)
                .singleElement()
                .extracting(StockReservation::getProductId, StockReservation::getStatus)
                .containsExactly(available.getId(), ReservationStatus.RELEASED);
    }

    @Test
    void recordsTheEventInTheInbox() {
        handle(item(product(1), 1));

        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, "OrderCreated");
        assertThat(inbox.getValue().getProcessedAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
    }

    @Test
    void ignoresAnEventThatWasAlreadyProcessed() {
        when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

        handle(new OrderCreatedEvent.Item(UUID.randomUUID(), 1, BigDecimal.TEN));

        verifyNoInteractions(productRepository, reservationRepository, outboxEventRepository);
        verifyNoMoreInteractions(inboxEventRepository);
    }

    @Test
    void givesBackTheStockOfACancelledOrder() {
        Product keyboard = product(8);
        keyboard.setReservedQty(2);
        StockReservation reservation = reserved(keyboard, 2);

        service.handleOrderCancelled(eventId, "OrderCancelled", orderId);

        assertThat(keyboard)
                .extracting(Product::getAvailableQty, Product::getReservedQty)
                .containsExactly(10, 0);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertRecordedInInbox("OrderCancelled");
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void onlyRecordsACancellationOfAnOrderWithoutReservations() {
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED))
                .thenReturn(List.of());

        service.handleOrderCancelled(eventId, "OrderCancelled", orderId);

        verifyNoInteractions(productRepository, outboxEventRepository);
        assertRecordedInInbox("OrderCancelled");
    }

    @Test
    void doesNotGiveBackTheStockTwiceForTheSameEvent() {
        when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

        service.handleOrderCancelled(eventId, "OrderCancelled", orderId);

        verifyNoInteractions(productRepository, reservationRepository, outboxEventRepository);
    }

    private StockReservation reserved(Product product, int quantity) {
        StockReservation reservation = new StockReservation();
        reservation.setOrderId(orderId);
        reservation.setProductId(product.getId());
        reservation.setQuantity(quantity);
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED))
                .thenReturn(List.of(reservation));
        return reservation;
    }

    private void assertRecordedInInbox(String eventType) {
        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, eventType);
    }

    private void assertRejected(String reason) {
        OutboxEvent outbox = savedOutboxEvent();
        assertThat(outbox)
                .extracting(OutboxEvent::getEventType, OutboxEvent::getAggregateId, OutboxEvent::getTraceparent)
                .containsExactly("StockRejected", orderId, TRACEPARENT);
        assertThat(objectMapper.readValue(outbox.getPayload(), StockRejectedEvent.class))
                .extracting(StockRejectedEvent::orderId, StockRejectedEvent::reason)
                .containsExactly(orderId, reason);
    }

    private OutboxEvent savedOutboxEvent() {
        ArgumentCaptor<OutboxEvent> outbox = ArgumentCaptor.captor();
        verify(outboxEventRepository).save(outbox.capture());
        return outbox.getValue();
    }

    private void handle(OrderCreatedEvent.Item... items) {
        OrderCreatedEvent event =
                new OrderCreatedEvent(orderId, UUID.randomUUID(), ORDER_TOTAL, List.of(items), Instant.now());
        service.handleOrderCreated(eventId, "OrderCreated", TRACEPARENT, event);
    }

    private Product product(int available) {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setAvailableQty(available);
        when(productRepository.findById(product.getId())).thenReturn(Optional.of(product));
        return product;
    }

    private static OrderCreatedEvent.Item item(Product product, int quantity) {
        return new OrderCreatedEvent.Item(product.getId(), quantity, BigDecimal.TEN);
    }
}
