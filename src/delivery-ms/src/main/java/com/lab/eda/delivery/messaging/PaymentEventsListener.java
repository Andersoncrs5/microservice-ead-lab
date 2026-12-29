package com.lab.eda.delivery.messaging;

import com.lab.eda.delivery.services.DeliveryService;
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
public class PaymentEventsListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventsListener.class);
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final DeliveryService deliveryService;
    private final ObjectMapper objectMapper;

    public PaymentEventsListener(DeliveryService deliveryService, ObjectMapper objectMapper) {
        this.deliveryService = deliveryService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "payment-events", groupId = "delivery-ms-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = headerAsString(record, HEADER_EVENT_TYPE);
        if (!"PaymentApproved".equalsIgnoreCase(eventType)) {
            log.debug("Ignoring eventType={} on payment-events", eventType);
            return;
        }

        UUID eventId = UUID.fromString(requiredHeader(record, HEADER_EVENT_ID));
        String traceparent = headerAsString(record, HEADER_TRACEPARENT);
        JsonNode root = readTree(record.value());

        UUID orderId = UUID.fromString(root.path("orderId").asString());
        String address = root.has("address") && !root.path("address").isNull()
                ? root.path("address").asString()
                : null;

        deliveryService.scheduleForOrder(eventId, eventType, traceparent, orderId, address);
    }

    private JsonNode readTree(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse PaymentApproved payload", ex);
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
