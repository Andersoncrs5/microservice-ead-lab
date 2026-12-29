package com.lab.eda.payment.services;

import com.lab.eda.payment.entities.InboxEvent;
import com.lab.eda.payment.entities.OutboxEvent;
import com.lab.eda.payment.entities.Payment;
import com.lab.eda.payment.entities.enums.OutboxStatus;
import com.lab.eda.payment.events.PaymentApprovedEvent;
import com.lab.eda.payment.events.PaymentRefundedEvent;
import com.lab.eda.payment.events.PaymentRefusedEvent;
import com.lab.eda.payment.repositories.InboxEventRepository;
import com.lab.eda.payment.repositories.OutboxEventRepository;
import com.lab.eda.payment.repositories.PaymentRepository;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final String AGGREGATE_TYPE_PAYMENT = "Payment";
    private static final String EVENT_TYPE_PAYMENT_APPROVED = "PaymentApproved";
    private static final String EVENT_TYPE_PAYMENT_REFUSED = "PaymentRefused";
    private static final String EVENT_TYPE_PAYMENT_REFUNDED = "PaymentRefunded";
    private static final String REASON_NO_AMOUNT = "The event has no amount to charge";

    private final PaymentRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final InboxEventRepository inboxEventRepository;
    private final PaymentGatewayClient gatewayClient;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public PaymentService(
            PaymentRepository paymentRepository,
            OutboxEventRepository outboxEventRepository,
            InboxEventRepository inboxEventRepository,
            PaymentGatewayClient gatewayClient,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.paymentRepository = paymentRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.inboxEventRepository = inboxEventRepository;
        this.gatewayClient = gatewayClient;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public void processPayment(UUID eventId, String eventType, String traceparent, UUID orderId, BigDecimal amount) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate payment event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        if (amount == null) {
            log.warn("Payment refused, the event has no amount eventId={} orderId={}", eventId, orderId);
            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_PAYMENT_REFUSED,
                    serialize(new PaymentRefusedEvent(orderId, null, null, REASON_NO_AMOUNT, Instant.now())),
                    traceparent);
            recordInboxEvent(eventId, eventType);
            return;
        }

        Payment payment = paymentRepository.findByOrderId(orderId).orElseGet(() -> {
            Payment created = new Payment();
            created.setOrderId(orderId);
            created.setAmount(amount);
            return created;
        });

        PaymentGatewayClient.GatewayDecision decision = gatewayClient.authorize(orderId, amount);
        if (decision.approved()) {
            payment.approve();
            Payment saved = paymentRepository.save(payment);
            recordAmount(saved);

            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_PAYMENT_APPROVED,
                    serialize(new PaymentApprovedEvent(orderId, saved.getId(), saved.getAmount(), Instant.now())),
                    traceparent);
        } else {
            payment.refuse();
            Payment saved = paymentRepository.save(payment);
            recordAmount(saved);
            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_PAYMENT_REFUSED,
                    serialize(new PaymentRefusedEvent(
                            orderId, saved.getId(), saved.getAmount(), decision.reason(), Instant.now())),
                    traceparent);
        }

        recordInboxEvent(eventId, eventType);
    }

    @Transactional
    public void refundPayment(UUID eventId, String eventType, String traceparent, UUID orderId) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate refund event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        paymentRepository.findByOrderId(orderId).ifPresent(payment -> {
            gatewayClient.refund(orderId, payment.getId(), payment.getAmount());
            payment.refund();
            Payment saved = paymentRepository.save(payment);
            recordAmount(saved);
            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_PAYMENT_REFUNDED,
                    serialize(new PaymentRefundedEvent(orderId, saved.getId(), saved.getAmount(), Instant.now())),
                    traceparent);
        });

        recordInboxEvent(eventId, eventType);
    }

    private void recordAmount(Payment payment) {
        DistributionSummary.builder("payment.amount")
                .description("Amount of the payments by resulting status")
                .tag("status", payment.getStatus().name())
                .register(meterRegistry)
                .record(payment.getAmount().doubleValue());
    }

    private void saveOutboxEvent(UUID orderId, String eventType, String payload, String traceparent) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType(AGGREGATE_TYPE_PAYMENT);
        outboxEvent.setAggregateId(orderId);
        outboxEvent.setEventType(eventType);
        outboxEvent.setPayload(payload);
        outboxEvent.setTraceparent(traceparent);
        outboxEvent.setStatus(OutboxStatus.PENDING);
        outboxEventRepository.save(outboxEvent);
    }

    private void recordInboxEvent(UUID eventId, String eventType) {
        InboxEvent inboxEvent = new InboxEvent();
        inboxEvent.setEventId(eventId);
        inboxEvent.setEventType(eventType);
        inboxEvent.setProcessedAt(Instant.now());
        inboxEventRepository.save(inboxEvent);
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize payment event", ex);
        }
    }
}
