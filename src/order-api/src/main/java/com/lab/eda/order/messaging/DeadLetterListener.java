package com.lab.eda.order.messaging;

import com.lab.eda.order.config.KafkaErrorHandlingConfig;
import com.lab.eda.order.services.DeadLetterService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

/** Stores the events that any service of the lab gave up on, so they can be inspected and reprocessed. */
@Component
public class DeadLetterListener {

    private static final String SPRING_KAFKA_HEADER_PREFIX = "kafka_";

    private final DeadLetterService deadLetterService;

    public DeadLetterListener(DeadLetterService deadLetterService) {
        this.deadLetterService = deadLetterService;
    }

    @KafkaListener(topics = KafkaErrorHandlingConfig.DEAD_LETTER_TOPIC, groupId = "order-api-dead-letters-group")
    public void onMessage(ConsumerRecord<String, String> record) {
        ConsumerRecord<String, String> original = new ConsumerRecord<>(
                text(record, KafkaHeaders.DLT_ORIGINAL_TOPIC),
                bytes(record, KafkaHeaders.DLT_ORIGINAL_PARTITION).getInt(),
                bytes(record, KafkaHeaders.DLT_ORIGINAL_OFFSET).getLong(),
                record.key(),
                record.value());
        for (Header header : record.headers()) {
            if (!isAboutTheFailure(header)) {
                original.headers().add(header);
            }
        }

        deadLetterService.record(
                original,
                text(record, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP),
                text(record, KafkaErrorHandlingConfig.HEADER_ERROR));
    }

    private static boolean isAboutTheFailure(Header header) {
        return header.key().startsWith(SPRING_KAFKA_HEADER_PREFIX)
                || KafkaErrorHandlingConfig.HEADER_ERROR.equals(header.key());
    }

    private static String text(ConsumerRecord<String, String> record, String name) {
        return new String(required(record, name), StandardCharsets.UTF_8);
    }

    private static ByteBuffer bytes(ConsumerRecord<String, String> record, String name) {
        return ByteBuffer.wrap(required(record, name));
    }

    private static byte[] required(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            throw new IllegalArgumentException("Missing required Kafka header: " + name);
        }
        return header.value();
    }
}
