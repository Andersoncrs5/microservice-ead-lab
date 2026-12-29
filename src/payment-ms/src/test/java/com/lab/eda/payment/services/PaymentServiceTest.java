package com.lab.eda.payment.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.payment.entities.InboxEvent;
import com.lab.eda.payment.entities.OutboxEvent;
import com.lab.eda.payment.entities.Payment;
import com.lab.eda.payment.entities.enums.OutboxStatus;
import com.lab.eda.payment.entities.enums.PaymentStatus;
import com.lab.eda.payment.events.PaymentApprovedEvent;
import com.lab.eda.payment.events.PaymentRefundedEvent;
import com.lab.eda.payment.events.PaymentRefusedEvent;
import com.lab.eda.payment.repositories.InboxEventRepository;
import com.lab.eda.payment.repositories.OutboxEventRepository;
import com.lab.eda.payment.repositories.PaymentRepository;
import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentService")
class PaymentServiceTest {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final BigDecimal AMOUNT = new BigDecimal("150.00");

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private InboxEventRepository inboxEventRepository;

    @Mock
    private PaymentGatewayClient gatewayClient;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(
                paymentRepository, outboxEventRepository, inboxEventRepository, gatewayClient, objectMapper, registry);
        lenient().when(paymentRepository.save(any())).thenAnswer(call -> {
            Payment payment = call.getArgument(0);
            payment.setId(paymentId);
            return payment;
        });
    }

    @Nested
    class ProcessPayment {

        @Test
        void savesAndAnnouncesAnApprovedPayment() {
            when(gatewayClient.authorize(orderId, AMOUNT)).thenReturn(new GatewayDecision(true, "Approved"));

            process();

            assertThat(savedPayment())
                    .extracting(Payment::getOrderId, Payment::getAmount, Payment::getStatus)
                    .containsExactly(orderId, AMOUNT, PaymentStatus.APPROVED);
            PaymentApprovedEvent event = announced("PaymentApproved", PaymentApprovedEvent.class);
            assertThat(event)
                    .extracting(
                            PaymentApprovedEvent::orderId,
                            PaymentApprovedEvent::paymentId,
                            PaymentApprovedEvent::amount)
                    .containsExactly(orderId, paymentId, AMOUNT);
            assertThat(event.occurredAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
            assertRecordedInInbox("StockReserved");
            assertThat(registry.get("payment.amount")
                            .tag("status", "APPROVED")
                            .summary()
                            .totalAmount())
                    .isEqualTo(150);
        }

        @Test
        void savesAndAnnouncesARefusedPaymentWithTheReason() {
            when(gatewayClient.authorize(orderId, AMOUNT)).thenReturn(new GatewayDecision(false, "No funds"));

            process();

            assertThat(savedPayment().getStatus()).isEqualTo(PaymentStatus.REFUSED);
            assertThat(announced("PaymentRefused", PaymentRefusedEvent.class))
                    .extracting(
                            PaymentRefusedEvent::orderId,
                            PaymentRefusedEvent::paymentId,
                            PaymentRefusedEvent::amount,
                            PaymentRefusedEvent::reason)
                    .containsExactly(orderId, paymentId, AMOUNT, "No funds");
            assertRecordedInInbox("StockReserved");
        }

        @Test
        void refusesAnEventWithoutAmountAndChargesNothing() {
            service.processPayment(eventId, "StockReserved", TRACEPARENT, orderId, null);

            assertThat(announced("PaymentRefused", PaymentRefusedEvent.class))
                    .extracting(
                            PaymentRefusedEvent::orderId,
                            PaymentRefusedEvent::paymentId,
                            PaymentRefusedEvent::amount,
                            PaymentRefusedEvent::reason)
                    .containsExactly(orderId, null, null, "The event has no amount to charge");
            assertRecordedInInbox("StockReserved");
            verifyNoInteractions(gatewayClient, paymentRepository);
        }

        @Test
        void reusesThePaymentTheOrderAlreadyHas() {
            Payment existing = payment(PaymentStatus.REFUSED);
            when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(existing));
            when(gatewayClient.authorize(orderId, AMOUNT)).thenReturn(new GatewayDecision(true, "Approved"));

            process();

            assertThat(savedPayment()).isSameAs(existing);
            assertThat(existing.getStatus()).isEqualTo(PaymentStatus.APPROVED);
        }

        @Test
        void doesNotChargeTwiceForTheSameEvent() {
            when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

            process();

            verifyNoInteractions(gatewayClient, paymentRepository, outboxEventRepository);
            verify(inboxEventRepository, never()).save(any());
        }

        @Test
        void recordsNothingWhenTheGatewayIsUnavailable() {
            when(gatewayClient.authorize(orderId, AMOUNT)).thenThrow(new IllegalStateException("gateway down"));

            assertThatThrownBy(this::process).hasMessage("gateway down");

            verify(paymentRepository, never()).save(any());
            verifyNoInteractions(outboxEventRepository);
            verify(inboxEventRepository, never()).save(any());
        }

        private void process() {
            service.processPayment(eventId, "StockReserved", TRACEPARENT, orderId, AMOUNT);
        }
    }

    @Nested
    class RefundPayment {

        @Test
        void refundsAnApprovedPaymentAndAnnouncesIt() {
            when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment(PaymentStatus.APPROVED)));

            refund();

            verify(gatewayClient).refund(orderId, paymentId, AMOUNT);
            assertThat(savedPayment().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
            assertThat(announced("PaymentRefunded", PaymentRefundedEvent.class))
                    .extracting(
                            PaymentRefundedEvent::orderId,
                            PaymentRefundedEvent::paymentId,
                            PaymentRefundedEvent::amount)
                    .containsExactly(orderId, paymentId, AMOUNT);
            assertRecordedInInbox("DeliveryFailed");
        }

        @Test
        void onlyRecordsTheEventWhenTheOrderHasNoPayment() {
            when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

            refund();

            verifyNoInteractions(gatewayClient, outboxEventRepository);
            assertRecordedInInbox("DeliveryFailed");
        }

        @Test
        void doesNotRefundTwiceForTheSameEvent() {
            when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

            refund();

            verifyNoInteractions(gatewayClient, paymentRepository, outboxEventRepository);
        }

        @Test
        void keepsThePaymentApprovedWhenTheRefundFails() {
            Payment payment = payment(PaymentStatus.APPROVED);
            when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));
            doThrow(new IllegalStateException("gateway down"))
                    .when(gatewayClient)
                    .refund(orderId, paymentId, AMOUNT);

            assertThatThrownBy(this::refund).hasMessage("gateway down");

            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
            verifyNoInteractions(outboxEventRepository);
            verify(inboxEventRepository, never()).save(any());
        }

        private void refund() {
            service.refundPayment(eventId, "DeliveryFailed", TRACEPARENT, orderId);
        }
    }

    private Payment savedPayment() {
        ArgumentCaptor<Payment> payment = ArgumentCaptor.captor();
        verify(paymentRepository).save(payment.capture());
        return payment.getValue();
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
                .containsExactly("Payment", orderId, eventType, TRACEPARENT, OutboxStatus.PENDING);
        return objectMapper.readValue(outbox.getValue().getPayload(), payloadType);
    }

    private void assertRecordedInInbox(String eventType) {
        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, eventType);
    }

    private Payment payment(PaymentStatus status) {
        Payment payment = new Payment();
        payment.setId(paymentId);
        payment.setOrderId(orderId);
        payment.setAmount(AMOUNT);
        payment.setStatus(status);
        return payment;
    }
}
