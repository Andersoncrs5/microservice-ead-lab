package com.lab.eda.inventory.messaging;

import static com.lab.eda.inventory.messaging.TestRecords.event;
import static com.lab.eda.inventory.messaging.TestRecords.header;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.inventory.events.OrderCreatedEvent;
import com.lab.eda.inventory.services.InventoryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderEventsListener")
class OrderEventsListenerTest {

    private static final String TOPIC = "order-events";

    private final UUID eventId = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Mock
    private InventoryService inventoryService;

    private OrderEventsListener listener;

    @BeforeEach
    void setUp() {
        listener = new OrderEventsListener(inventoryService, objectMapper);
    }

    @Test
    void passesOrderCreatedToTheService() {
        OrderCreatedEvent order = orderCreated();

        listener.onMessage(header(
                event(TOPIC, eventId.toString(), "OrderCreated", objectMapper.writeValueAsString(order)),
                "traceparent",
                "trace"));

        verify(inventoryService).handleOrderCreated(eventId, "OrderCreated", "trace", order);
    }

    @Test
    void acceptsEventsWithoutATrace() {
        OrderCreatedEvent order = orderCreated();

        listener.onMessage(event(TOPIC, eventId.toString(), "OrderCreated", objectMapper.writeValueAsString(order)));

        verify(inventoryService).handleOrderCreated(eventId, "OrderCreated", null, order);
    }

    @Test
    void passesOrderCancelledToTheService() {
        UUID orderId = UUID.randomUUID();

        listener.onMessage(event(
                TOPIC,
                eventId.toString(),
                "OrderCancelled",
                "{\"orderId\": \"" + orderId + "\", \"reason\": \"Payment refused\"}"));

        verify(inventoryService).handleOrderCancelled(eventId, "OrderCancelled", orderId);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"OrderConfirmed", "SomethingElse"})
    void ignoresOtherEvents(String eventType) {
        listener.onMessage(event(TOPIC, eventId.toString(), eventType, "{}"));

        verifyNoInteractions(inventoryService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void failsWhenTheEventIdIsMissing(String missing) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, missing, "OrderCreated", "{}")))
                .withMessage("Missing required Kafka header: eventId");
        verifyNoInteractions(inventoryService);
    }

    @Test
    void failsWhenThePayloadIsNotValidJson() {
        assertThatIllegalStateException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, eventId.toString(), "OrderCreated", "not json")))
                .withMessage("Failed to deserialize OrderCreatedEvent")
                .withCauseInstanceOf(tools.jackson.core.JacksonException.class);
        verifyNoInteractions(inventoryService);
    }

    private static OrderCreatedEvent orderCreated() {
        return new OrderCreatedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("20.00"),
                List.of(new OrderCreatedEvent.Item(UUID.randomUUID(), 2, new BigDecimal("10.00"))),
                Instant.parse("2026-01-15T12:00:00Z"));
    }
}
