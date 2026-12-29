package com.lab.eda.order.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lab.eda.order.dto.request.CreateOrderRequest;
import com.lab.eda.order.dto.request.OrderItemRequest;
import com.lab.eda.order.dto.response.OrderItemResponse;
import com.lab.eda.order.dto.response.OrderResponse;
import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.OrderItem;
import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.events.OrderCreatedEvent;
import com.lab.eda.order.repositories.OrderRepository;
import com.lab.eda.order.repositories.OutboxEventRepository;
import com.lab.eda.order.shared.exceptions.OrderNotFoundException;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderService")
class OrderServiceTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private final UUID orderId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID keyboard = UUID.randomUUID();
    private final UUID mouse = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private Tracer tracer;

    private OrderService service;

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, outboxEventRepository, objectMapper, tracer);
        lenient().when(orderRepository.save(any())).thenAnswer(call -> {
            Order order = call.getArgument(0);
            order.setId(orderId);
            return order;
        });
    }

    @Nested
    class CreateOrder {

        @Test
        void returnsThePendingOrderWithItsTotal() {
            OrderResponse response = createOrder();

            assertThat(response)
                    .extracting(OrderResponse::id, OrderResponse::customerId, OrderResponse::status)
                    .containsExactly(orderId, customerId, OrderStatus.PENDING);
            assertThat(response.total()).isEqualByComparingTo("250.00");
            assertThat(response.items())
                    .extracting(OrderItemResponse::productId, OrderItemResponse::quantity, OrderItemResponse::unitPrice)
                    .containsExactly(
                            tuple(keyboard, 2, new BigDecimal("100.00")), tuple(mouse, 1, new BigDecimal("50.00")));
        }

        @Test
        void writesOrderCreatedToTheOutbox() {
            createOrder();

            OutboxEvent outbox = savedOutboxEvent();
            assertThat(outbox)
                    .extracting(
                            OutboxEvent::getAggregateType,
                            OutboxEvent::getAggregateId,
                            OutboxEvent::getEventType,
                            OutboxEvent::getStatus)
                    .containsExactly("Order", orderId, "OrderCreated", OutboxStatus.PENDING);
            OrderCreatedEvent event = objectMapper.readValue(outbox.getPayload(), OrderCreatedEvent.class);
            assertThat(event)
                    .extracting(OrderCreatedEvent::orderId, OrderCreatedEvent::customerId)
                    .containsExactly(orderId, customerId);
            assertThat(event.total()).isEqualByComparingTo("250.00");
            assertThat(event.items())
                    .containsExactly(
                            new OrderCreatedEvent.Item(keyboard, 2, new BigDecimal("100.00")),
                            new OrderCreatedEvent.Item(mouse, 1, new BigDecimal("50.00")));
            assertThat(event.occurredAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
        }

        @ParameterizedTest(name = "sampled={0} -> flag {1}")
        @CsvSource({"true, 01", "false, 00", ", 00"})
        void keepsTheCurrentTraceInW3cFormat(Boolean sampled, String flag) {
            TraceContext context = mock();
            when(context.traceId()).thenReturn(TRACE_ID);
            when(context.spanId()).thenReturn(SPAN_ID);
            when(context.sampled()).thenReturn(sampled);
            Span span = mock();
            when(span.context()).thenReturn(context);
            when(tracer.currentSpan()).thenReturn(span);

            createOrder();

            assertThat(savedOutboxEvent().getTraceparent()).isEqualTo("00-" + TRACE_ID + "-" + SPAN_ID + "-" + flag);
        }

        @Test
        void leavesTheTraceEmptyWhenThereIsNoSpan() {
            createOrder();

            assertThat(savedOutboxEvent().getTraceparent()).isNull();
        }

        private OrderResponse createOrder() {
            return service.createOrder(new CreateOrderRequest(
                    customerId,
                    List.of(
                            new OrderItemRequest(keyboard, 2, new BigDecimal("100.00")),
                            new OrderItemRequest(mouse, 1, new BigDecimal("50.00")))));
        }

        private OutboxEvent savedOutboxEvent() {
            ArgumentCaptor<OutboxEvent> outbox = ArgumentCaptor.captor();
            verify(outboxEventRepository).save(outbox.capture());
            return outbox.getValue();
        }
    }

    @Nested
    class GetOrder {

        @Test
        void returnsTheOrderWithItsItems() {
            Order order = new Order();
            order.setId(orderId);
            order.setCustomerId(customerId);
            order.setStatus(OrderStatus.CONFIRMED);
            OrderItem item = new OrderItem();
            item.setProductId(keyboard);
            item.setQuantity(1);
            item.setUnitPrice(BigDecimal.TEN);
            order.addItem(item);
            when(orderRepository.findWithItemsById(orderId)).thenReturn(Optional.of(order));

            OrderResponse response = service.getOrder(orderId);

            assertThat(response)
                    .extracting(OrderResponse::id, OrderResponse::customerId, OrderResponse::status)
                    .containsExactly(orderId, customerId, OrderStatus.CONFIRMED);
            assertThat(response.items())
                    .extracting(OrderItemResponse::productId)
                    .containsExactly(keyboard);
        }

        @Test
        void failsWhenTheOrderDoesNotExist() {
            when(orderRepository.findWithItemsById(orderId)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getOrder(orderId))
                    .isInstanceOf(OrderNotFoundException.class)
                    .hasMessage("Order not found: " + orderId);
        }
    }
}
