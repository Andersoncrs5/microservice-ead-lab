package com.lab.eda.notification.messaging;

import com.lab.eda.notification.services.NotificationService;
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
public class OrderOutcomeListener {

    private static final Logger log = LoggerFactory.getLogger(OrderOutcomeListener.class);
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    public OrderOutcomeListener(NotificationService notificationService, ObjectMapper objectMapper) {
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "order-events", groupId = "notification-ms-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = headerAsString(record, HEADER_EVENT_TYPE);
        if (!"OrderConfirmed".equals(eventType) && !"OrderCancelled".equals(eventType)) {
            log.debug("Ignoring eventType={} on order-events", eventType);
            return;
        }

        UUID eventId = UUID.fromString(requiredHeader(record, HEADER_EVENT_ID));
        JsonNode root = readTree(record.value());
        UUID orderId = UUID.fromString(root.path("orderId").asText());
        String reason = root.has("reason") && !root.path("reason").isNull()
                ? root.path("reason").asText()
                : null;

        notificationService.notifyOrderOutcome(eventId, eventType, orderId, reason);
    }

    private JsonNode readTree(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse order outcome payload", ex);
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
