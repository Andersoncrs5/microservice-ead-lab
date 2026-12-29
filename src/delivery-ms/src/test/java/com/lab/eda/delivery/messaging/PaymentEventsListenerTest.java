package com.lab.eda.delivery.messaging;

import static com.lab.eda.delivery.messaging.TestRecords.event;
import static com.lab.eda.delivery.messaging.TestRecords.header;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.delivery.services.DeliveryService;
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
@DisplayName("PaymentEventsListener")
class PaymentEventsListenerTest {

    private static final String TOPIC = "payment-events";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @Mock
    private DeliveryService deliveryService;

    private PaymentEventsListener listener;

    @BeforeEach
    void setUp() {
        listener =
                new PaymentEventsListener(deliveryService, JsonMapper.builder().build());
    }

    @Test
    void schedulesTheDeliveryToTheAddressInTheEvent() {
        listener.onMessage(header(
                event(TOPIC, eventId.toString(), "PaymentApproved", payload(", \"address\": \"Rua A, 1\"")),
                "traceparent",
                "trace"));

        verify(deliveryService).scheduleForOrder(eventId, "PaymentApproved", "trace", orderId, "Rua A, 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ", \"address\": null"})
    void passesNoAddressWhenTheEventHasNone(String addressField) {
        listener.onMessage(event(TOPIC, eventId.toString(), "PaymentApproved", payload(addressField)));

        verify(deliveryService).scheduleForOrder(eventId, "PaymentApproved", null, orderId, null);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"PaymentRefused", "PaymentRefunded", "SomethingElse"})
    void ignoresOtherEvents(String eventType) {
        listener.onMessage(event(TOPIC, eventId.toString(), eventType, payload("")));

        verifyNoInteractions(deliveryService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void failsWhenTheEventIdIsMissing(String missing) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, missing, "PaymentApproved", payload(""))))
                .withMessage("Missing required Kafka header: eventId");
        verifyNoInteractions(deliveryService);
    }

    @Test
    void failsWhenThePayloadIsNotValidJson() {
        assertThatIllegalStateException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, eventId.toString(), "PaymentApproved", "not json")))
                .withMessage("Failed to parse PaymentApproved payload");
        verifyNoInteractions(deliveryService);
    }

    private String payload(String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
