package com.lab.eda.order.messaging;

import com.lab.eda.order.services.OrderSagaService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class SagaResultListener {

    private static final Logger log = LoggerFactory.getLogger(SagaResultListener.class);
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final OrderSagaService orderSagaService;
    private final ObjectMapper objectMapper;

    public SagaResultListener(OrderSagaService orderSagaService, ObjectMapper objectMapper) {
        this.orderSagaService = orderSagaService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = {"inventory-events", "payment-events", "delivery-events"},
            groupId = "order-api-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = headerAsString(record, HEADER_EVENT_TYPE);
        if (eventType == null) {
            log.debug("Ignoring record without eventType header on topic={}", record.topic());
            return;
        }

        UUID eventId = UUID.fromString(requiredHeader(record, HEADER_EVENT_ID));
        String traceparent = headerAsString(record, HEADER_TRACEPARENT);
        JsonNode root = readTree(record.value());
        UUID orderId = UUID.fromString(root.path("orderId").asString());

        switch (eventType) {
            case "DeliveryScheduled" -> orderSagaService.confirmOrder(eventId, eventType, traceparent, orderId);
            case "StockRejected", "PaymentRefused", "DeliveryFailed" -> {
                String reason = root.has("reason") && !root.path("reason").isNull()
                        ? root.path("reason").asString()
                        : eventType;
                orderSagaService.cancelOrder(eventId, eventType, traceparent, orderId, reason);
            }
            default -> log.debug("Ignoring intermediate eventType={} on topic={}", eventType, record.topic());
        }
    }

    private JsonNode readTree(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse saga result payload", ex);
        }
    }

    private String requiredHeader(ConsumerRecord<String, String> record, String name) {
        String value = headerAsString(record, name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required Kafka header: " + name);
        }
        return value;
    }

    private String headerAsString(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
