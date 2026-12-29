package com.lab.eda.order.services;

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
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class OrderSagaService {

    private static final Logger log = LoggerFactory.getLogger(OrderSagaService.class);
    private static final String AGGREGATE_TYPE_ORDER = "Order";
    private static final String EVENT_TYPE_ORDER_CONFIRMED = "OrderConfirmed";
    private static final String EVENT_TYPE_ORDER_CANCELLED = "OrderCancelled";

    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final InboxEventRepository inboxEventRepository;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public OrderSagaService(
            OrderRepository orderRepository,
            OutboxEventRepository outboxEventRepository,
            InboxEventRepository inboxEventRepository,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.orderRepository = orderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.inboxEventRepository = inboxEventRepository;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public void confirmOrder(UUID eventId, String eventType, String traceparent, UUID orderId) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate saga event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            log.warn("Order not found for confirm eventId={} orderId={}", eventId, orderId);
            recordInboxEvent(eventId, eventType);
            return;
        }

        if (order.getStatus() == OrderStatus.PENDING) {
            order.setStatus(OrderStatus.CONFIRMED);
            orderRepository.save(order);

            saveOutboxEvent(
                    order.getId(),
                    EVENT_TYPE_ORDER_CONFIRMED,
                    serialize(new OrderConfirmedEvent(order.getId(), order.getCustomerId(), Instant.now())),
                    traceparent);
            recordSagaEnd(order, eventType);
            log.info("Order confirmed orderId={}", orderId);
        }

        recordInboxEvent(eventId, eventType);
    }

    @Transactional
    public void cancelOrder(UUID eventId, String eventType, String traceparent, UUID orderId, String reason) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate saga event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            log.warn("Order not found for cancel eventId={} orderId={}", eventId, orderId);
            recordInboxEvent(eventId, eventType);
            return;
        }

        if (order.getStatus() != OrderStatus.CANCELLED) {
            order.setStatus(OrderStatus.CANCELLED);
            orderRepository.save(order);

            saveOutboxEvent(
                    order.getId(),
                    EVENT_TYPE_ORDER_CANCELLED,
                    serialize(new OrderCancelledEvent(order.getId(), order.getCustomerId(), reason, Instant.now())),
                    traceparent);
            recordSagaEnd(order, eventType);
            log.info("Order cancelled orderId={} reason={}", orderId, reason);
        }

        recordInboxEvent(eventId, eventType);
    }

    /** From the order's creation to its final status, by outcome and by the event that decided it. */
    private void recordSagaEnd(Order order, String cause) {
        Timer.builder("order.saga.duration")
                .description("Time from the creation of an order to its final status")
                .tag("outcome", order.getStatus().name())
                .tag("cause", cause)
                .register(meterRegistry)
                .record(Duration.between(order.getCreatedAt(), Instant.now()));
    }

    private void saveOutboxEvent(UUID orderId, String eventType, String payload, String traceparent) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType(AGGREGATE_TYPE_ORDER);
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
            throw new IllegalStateException("Failed to serialize order saga event", ex);
        }
    }
}
