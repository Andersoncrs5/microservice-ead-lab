package com.lab.eda.payment.messaging;

import com.lab.eda.payment.services.PaymentService;
import java.math.BigDecimal;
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
public class SagaPaymentListener {

    private static final Logger log = LoggerFactory.getLogger(SagaPaymentListener.class);
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final PaymentService paymentService;
    private final ObjectMapper objectMapper;

    public SagaPaymentListener(PaymentService paymentService, ObjectMapper objectMapper) {
        this.paymentService = paymentService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = {"inventory-events", "delivery-events"},
            groupId = "payment-ms-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = headerAsString(record, HEADER_EVENT_TYPE);
        if (eventType == null) {
            log.debug("Ignoring record without eventType header");
            return;
        }

        UUID eventId = UUID.fromString(requiredHeader(record, HEADER_EVENT_ID));
        String traceparent = headerAsString(record, HEADER_TRACEPARENT);
        JsonNode root = readTree(record.value());

        if ("StockReserved".equalsIgnoreCase(eventType)) {
            UUID orderId = UUID.fromString(root.path("orderId").asString());
            BigDecimal amount = extractAmount(root);
            paymentService.processPayment(eventId, eventType, traceparent, orderId, amount);
        } else if ("DeliveryFailed".equalsIgnoreCase(eventType)) {
            UUID orderId = UUID.fromString(root.path("orderId").asString());
            paymentService.refundPayment(eventId, eventType, traceparent, orderId);
        }
    }

    /** Null when the event has no amount, which PaymentService refuses. */
    private BigDecimal extractAmount(JsonNode root) {
        if (root.has("amount")
                && !root.path("amount").isMissingNode()
                && !root.path("amount").isNull()) {
            return root.path("amount").decimalValue();
        }
        if (root.has("total")
                && !root.path("total").isMissingNode()
                && !root.path("total").isNull()) {
            return root.path("total").decimalValue();
        }
        return null;
    }

    private JsonNode readTree(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse payment event payload", ex);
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
