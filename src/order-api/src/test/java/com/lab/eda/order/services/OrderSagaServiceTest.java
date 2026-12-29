package com.lab.eda.order.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.order.entities.InboxEvent;
import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.events.OrderCancelledEvent;
import com.lab.eda.order.events.OrderConfirmedEvent;
import com.lab.eda.order.repositories.InboxEventRepository;
import com.lab.eda.order.repositories.OrderRepository;
import com.lab.eda.order.repositories.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderSagaService")
class OrderSagaServiceTest {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private InboxEventRepository inboxEventRepository;

    private OrderSagaService service;

    @BeforeEach
    void setUp() {
        service = new OrderSagaService(
                orderRepository, outboxEventRepository, inboxEventRepository, objectMapper, registry);
    }

    @Nested
    class Confirm {

        @Test
        void confirmsAPendingOrderAndAnnouncesIt() {
            Order order = storedOrder(OrderStatus.PENDING);

            confirm();

            assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
            verify(orderRepository).save(order);
            assertThat(announced("OrderConfirmed", OrderConfirmedEvent.class))
                    .extracting(OrderConfirmedEvent::orderId, OrderConfirmedEvent::customerId)
                    .containsExactly(orderId, customerId);
            assertRecordedInInbox("DeliveryScheduled");
            assertSagaMeasured("CONFIRMED", "DeliveryScheduled");
        }

        @ParameterizedTest
        @EnumSource(
                value = OrderStatus.class,
                names = {"CONFIRMED", "CANCELLED"})
        void leavesAFinishedOrderAsItIs(OrderStatus status) {
            Order order = storedOrder(status);

            confirm();

            assertThat(order.getStatus()).isEqualTo(status);
            verifyNoInteractions(outboxEventRepository);
            assertRecordedInInbox("DeliveryScheduled");
        }

        @Test
        void onlyRecordsTheEventWhenTheOrderIsUnknown() {
            when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

            confirm();

            verifyNoInteractions(outboxEventRepository);
            assertRecordedInInbox("DeliveryScheduled");
        }

        @Test
        void ignoresAnEventThatWasAlreadyProcessed() {
            when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

            confirm();

            assertNothingHappened();
        }

        private void confirm() {
            service.confirmOrder(eventId, "DeliveryScheduled", TRACEPARENT, orderId);
        }
    }

    @Nested
    class Cancel {

        @ParameterizedTest
        @EnumSource(
                value = OrderStatus.class,
                names = {"PENDING", "CONFIRMED"})
        void cancelsTheOrderAndAnnouncesTheReason(OrderStatus status) {
            Order order = storedOrder(status);

            cancel();

            assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            verify(orderRepository).save(order);
            assertThat(announced("OrderCancelled", OrderCancelledEvent.class))
                    .extracting(
                            OrderCancelledEvent::orderId, OrderCancelledEvent::customerId, OrderCancelledEvent::reason)
                    .containsExactly(orderId, customerId, "Out of stock");
            assertRecordedInInbox("StockRejected");
            assertSagaMeasured("CANCELLED", "StockRejected");
        }

        @Test
        void doesNotAnnounceAnOrderThatWasAlreadyCancelled() {
            storedOrder(OrderStatus.CANCELLED);

            cancel();

            verifyNoInteractions(outboxEventRepository);
            assertRecordedInInbox("StockRejected");
        }

        @Test
        void onlyRecordsTheEventWhenTheOrderIsUnknown() {
            when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

            cancel();

            verifyNoInteractions(outboxEventRepository);
            assertRecordedInInbox("StockRejected");
        }

        @Test
        void ignoresAnEventThatWasAlreadyProcessed() {
            when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

            cancel();

            assertNothingHappened();
        }

        private void cancel() {
            service.cancelOrder(eventId, "StockRejected", TRACEPARENT, orderId, "Out of stock");
        }
    }

    private Order storedOrder(OrderStatus status) {
        Order order = new Order();
        order.setId(orderId);
        order.setCustomerId(customerId);
        order.setStatus(status);
        order.setCreatedAt(Instant.now().minusSeconds(12));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        return order;
    }

    private <T> T announced(String eventType, Class<T> payloadType) {
        ArgumentCaptor<OutboxEvent> outbox = ArgumentCaptor.captor();
        verify(outboxEventRepository).save(outbox.capture());
        assertThat(outbox.getValue())
                .extracting(
                        OutboxEvent::getAggregateType,
                        OutboxEvent::getAggregateId,
                        OutboxEvent::getEventType,
                        OutboxEvent::getTraceparent,
                        OutboxEvent::getStatus)
                .containsExactly("Order", orderId, eventType, TRACEPARENT, OutboxStatus.PENDING);
        return objectMapper.readValue(outbox.getValue().getPayload(), payloadType);
    }

    private void assertRecordedInInbox(String eventType) {
        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, eventType);
    }

    private void assertSagaMeasured(String outcome, String cause) {
        assertThat(registry.get("order.saga.duration")
                        .tags("outcome", outcome, "cause", cause)
                        .timer()
                        .totalTime(TimeUnit.SECONDS))
                .isBetween(12.0, 20.0);
    }

    private void assertNothingHappened() {
        verifyNoInteractions(orderRepository, outboxEventRepository);
        verify(inboxEventRepository, never()).save(any());
    }
}
