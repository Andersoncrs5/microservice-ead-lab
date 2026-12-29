package com.lab.eda.notification.messaging;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Builds the Kafka records the listeners receive. */
final class TestRecords {

    private TestRecords() {}

    static ConsumerRecord<String, String> event(String topic, String eventId, String eventType, String payload) {
        ConsumerRecord<String, String> event = new ConsumerRecord<>(topic, 0, 0L, "key", payload);
        header(event, "eventId", eventId);
        header(event, "eventType", eventType);
        return event;
    }

    static ConsumerRecord<String, String> header(ConsumerRecord<String, String> event, String name, String value) {
        event.headers().add(name, value == null ? null : value.getBytes(StandardCharsets.UTF_8));
        return event;
    }
}
