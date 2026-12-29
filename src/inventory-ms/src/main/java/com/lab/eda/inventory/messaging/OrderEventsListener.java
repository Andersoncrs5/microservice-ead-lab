package com.lab.eda.inventory.messaging;

import com.lab.eda.inventory.events.OrderCreatedEvent;
import com.lab.eda.inventory.services.InventoryService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class OrderEventsListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventsListener.class);
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final InventoryService inventoryService;
    private final ObjectMapper objectMapper;

    public OrderEventsListener(InventoryService inventoryService, ObjectMapper objectMapper) {
        this.inventoryService = inventoryService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "order-events", groupId = "inventory-ms-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = headerAsString(record, HEADER_EVENT_TYPE);
        if (eventType == null) {
            log.error("Ignoring eventType because event type come null");

            return;
        }

        if ("OrderCreated".equals(eventType)) {
            UUID eventId = UUID.fromString(requiredHeader(record, HEADER_EVENT_ID));
            String traceparent = headerAsString(record, HEADER_TRACEPARENT);
            OrderCreatedEvent event = deserializeOrderCreated(record.value());

            inventoryService.handleOrderCreated(eventId, eventType, traceparent, event);
        }

        log.debug("Ignoring eventType={} on order-events", eventType);
    }

    private OrderCreatedEvent deserializeOrderCreated(String payload) {
        try {
            return objectMapper.readValue(payload, OrderCreatedEvent.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize OrderCreatedEvent", ex);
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
