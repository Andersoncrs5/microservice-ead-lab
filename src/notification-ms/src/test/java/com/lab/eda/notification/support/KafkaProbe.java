package com.lab.eda.notification.support;

import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

/** Plays the other services in a test: sends events to the broker and reads what the service published. */
public final class KafkaProbe implements AutoCloseable {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final String bootstrapServers;
    private final KafkaProducer<String, String> producer;

    KafkaProbe(String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
        this.producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", bootstrapServers), new StringSerializer(), new StringSerializer());
    }

    /** Sends an event keyed by order id and returns the partition it was written to. */
    public int send(String topic, UUID orderId, UUID eventId, String eventType, String traceparent, String payload) {
        return send(topic, null, orderId, eventId, eventType, traceparent, payload);
    }

    /** Sends to a given partition. Events in one partition are consumed in order, so a later one can act as a marker. */
    public int send(
            String topic,
            Integer partition,
            UUID orderId,
            UUID eventId,
            String eventType,
            String traceparent,
            String payload) {
        ProducerRecord<String, String> event = new ProducerRecord<>(topic, partition, orderId.toString(), payload);
        addHeader(event, "eventId", eventId.toString());
        addHeader(event, "eventType", eventType);
        addHeader(event, "traceparent", traceparent);
        try {
            return producer.send(event)
                    .get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)
                    .partition();
        } catch (Exception ex) {
            throw new IllegalStateException("Could not send the test event to " + topic, ex);
        }
    }

    /** Waits until the topic has an event of this type for the order and returns the first one. */
    public ConsumerRecord<String, String> awaitEvent(String topic, UUID orderId, String eventType) {
        return await("event " + eventType + " for order " + orderId + " on " + topic)
                .atMost(TIMEOUT)
                .until(
                        () -> eventsFor(topic, orderId).stream()
                                .filter(event -> eventType.equals(header(event, "eventType")))
                                .findFirst()
                                .orElse(null),
                        Objects::nonNull);
    }

    /** Every event currently on the topic for the order. */
    public List<ConsumerRecord<String, String>> eventsFor(String topic, UUID orderId) {
        List<ConsumerRecord<String, String>> events = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", bootstrapServers), new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(info -> new TopicPartition(topic, info.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < end.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(event -> {
                    if (orderId.toString().equals(event.key())) {
                        events.add(event);
                    }
                });
            }
        }
        return events;
    }

    public static String header(ConsumerRecord<String, String> event, String name) {
        Header header = event.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        producer.close();
    }

    private static void addHeader(ProducerRecord<String, String> event, String name, String value) {
        if (value != null) {
            event.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }
}
