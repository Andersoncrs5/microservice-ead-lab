package com.lab.eda.order.messaging;

import static com.lab.eda.order.messaging.TestRecords.event;
import static com.lab.eda.order.messaging.TestRecords.header;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.order.services.OrderSagaService;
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
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("SagaResultListener")
class SagaResultListenerTest {

    private static final String TOPIC = "inventory-events";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @Mock
    private OrderSagaService orderSagaService;

    private SagaResultListener listener;

    @BeforeEach
    void setUp() {
        listener = new SagaResultListener(orderSagaService, JsonMapper.builder().build());
    }

    @Test
    void confirmsTheOrderWhenTheDeliveryIsScheduled() {
        listener.onMessage(header(
                event("delivery-events", eventId.toString(), "DeliveryScheduled", payload("")),
                "traceparent",
                "trace"));

        verify(orderSagaService).confirmOrder(eventId, "DeliveryScheduled", "trace", orderId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"StockRejected", "PaymentRefused", "DeliveryFailed"})
    void cancelsTheOrderWhenAnyStepFails(String eventType) {
        listener.onMessage(header(
                event(TOPIC, eventId.toString(), eventType, payload(", \"reason\": \"Because\"")),
                "traceparent",
                "trace"));

        verify(orderSagaService).cancelOrder(eventId, eventType, "trace", orderId, "Because");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ", \"reason\": null"})
    void usesTheEventTypeAsReasonWhenThereIsNone(String reasonField) {
        listener.onMessage(event(TOPIC, eventId.toString(), "StockRejected", payload(reasonField)));

        verify(orderSagaService).cancelOrder(eventId, "StockRejected", null, orderId, "StockRejected");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"StockReserved", "PaymentApproved", "PaymentRefunded", "SomethingElse"})
    void ignoresIntermediateEvents(String eventType) {
        listener.onMessage(event(TOPIC, eventId.toString(), eventType, payload("")));

        verifyNoInteractions(orderSagaService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void failsWhenTheEventIdIsMissing(String missing) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, missing, "StockRejected", payload(""))))
                .withMessage("Missing required Kafka header: eventId");
        verifyNoInteractions(orderSagaService);
    }

    @Test
    void failsWhenThePayloadIsNotValidJson() {
        assertThatIllegalStateException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, eventId.toString(), "StockRejected", "not json")))
                .withMessage("Failed to parse saga result payload");
        verifyNoInteractions(orderSagaService);
    }

    private String payload(String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
