package com.lab.eda.payment.messaging;

import static com.lab.eda.payment.messaging.TestRecords.event;
import static com.lab.eda.payment.messaging.TestRecords.header;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.payment.services.PaymentService;
import java.math.BigDecimal;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("SagaPaymentListener")
class SagaPaymentListenerTest {

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @Mock
    private PaymentService paymentService;

    private SagaPaymentListener listener;

    @BeforeEach
    void setUp() {
        listener = new SagaPaymentListener(paymentService, JsonMapper.builder().build());
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "\"amount\": 25.50                  | 25.50",
                "\"total\": 99.90                   | 99.90",
                "\"amount\": 10.00, \"total\": 99.90 | 10.00",
                "\"amount\": null, \"total\": 99.90  | 99.90"
            })
    void chargesTheAmountInTheEvent(String amountFields, BigDecimal expected) {
        listener.onMessage(header(stockReserved(", " + amountFields), "traceparent", "trace"));

        ArgumentCaptor<BigDecimal> amount = ArgumentCaptor.captor();
        verify(paymentService)
                .processPayment(eq(eventId), eq("StockReserved"), eq("trace"), eq(orderId), amount.capture());
        assertThat(amount.getValue()).isEqualByComparingTo(expected);
    }

    @Test
    void chargesOneWhenTheEventHasNoAmount() {
        listener.onMessage(stockReserved(""));

        verify(paymentService).processPayment(eventId, "StockReserved", null, orderId, BigDecimal.ONE);
    }

    @Test
    void refundsWhenTheDeliveryFails() {
        listener.onMessage(header(
                event("delivery-events", eventId.toString(), "DeliveryFailed", payload("")), "traceparent", "trace"));

        verify(paymentService).refundPayment(eventId, "DeliveryFailed", "trace", orderId);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"StockRejected", "DeliveryScheduled", "SomethingElse"})
    void ignoresOtherEvents(String eventType) {
        listener.onMessage(event("inventory-events", eventId.toString(), eventType, payload("")));

        verifyNoInteractions(paymentService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void failsWhenTheEventIdIsMissing(String missing) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event("inventory-events", missing, "StockReserved", payload(""))))
                .withMessage("Missing required Kafka header: eventId");
        verifyNoInteractions(paymentService);
    }

    @Test
    void failsWhenThePayloadIsNotValidJson() {
        assertThatIllegalStateException()
                .isThrownBy(() ->
                        listener.onMessage(event("inventory-events", eventId.toString(), "StockReserved", "not json")))
                .withMessage("Failed to parse payment event payload");
        verifyNoInteractions(paymentService);
    }

    private ConsumerRecord<String, String> stockReserved(String extraFields) {
        return event("inventory-events", eventId.toString(), "StockReserved", payload(extraFields));
    }

    private String payload(String extraFields) {
        return "{\"orderId\": \"" + orderId + "\"" + extraFields + "}";
    }
}
