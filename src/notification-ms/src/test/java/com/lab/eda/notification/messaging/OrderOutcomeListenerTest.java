package com.lab.eda.notification.messaging;

import static com.lab.eda.notification.messaging.TestRecords.event;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.notification.services.NotificationService;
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
@DisplayName("OrderOutcomeListener")
class OrderOutcomeListenerTest {

    private static final String TOPIC = "order-events";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @Mock
    private NotificationService notificationService;

    private OrderOutcomeListener listener;

    @BeforeEach
    void setUp() {
        listener = new OrderOutcomeListener(
                notificationService, JsonMapper.builder().build());
    }

    @Test
    void notifiesAConfirmedOrder() {
        listener.onMessage(event(TOPIC, eventId.toString(), "OrderConfirmed", payload("")));

        verify(notificationService).notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);
    }

    @Test
    void notifiesACancelledOrderWithTheReason() {
        listener.onMessage(
                event(TOPIC, eventId.toString(), "OrderCancelled", payload(", \"reason\": \"Out of stock\"")));

        verify(notificationService).notifyOrderOutcome(eventId, "OrderCancelled", orderId, "Out of stock");
    }

    @Test
    void passesNoReasonWhenItIsNull() {
        listener.onMessage(event(TOPIC, eventId.toString(), "OrderCancelled", payload(", \"reason\": null")));

        verify(notificationService).notifyOrderOutcome(eventId, "OrderCancelled", orderId, null);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"OrderCreated", "SomethingElse"})
    void ignoresOtherEvents(String eventType) {
        listener.onMessage(event(TOPIC, eventId.toString(), eventType, payload("")));

        verifyNoInteractions(notificationService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void failsWhenTheEventIdIsMissing(String missing) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, missing, "OrderConfirmed", payload(""))))
                .withMessage("Missing required Kafka header: eventId");
        verifyNoInteractions(notificationService);
    }

    @Test
    void failsWhenThePayloadIsNotValidJson() {
        assertThatIllegalStateException()
                .isThrownBy(() -> listener.onMessage(event(TOPIC, eventId.toString(), "OrderConfirmed", "not json")))
                .withMessage("Failed to parse order outcome payload");
        verifyNoInteractions(notificationService);
    }

    private String payload(String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
