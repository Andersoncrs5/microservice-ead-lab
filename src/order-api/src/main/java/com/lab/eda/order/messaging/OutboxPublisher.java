package com.lab.eda.order.messaging;

import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.repositories.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final String ORDER_TOPIC = "order-events";
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";
    private static final String CIRCUIT_BREAKER_NAME = "outbox-kafka-publisher";

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final CircuitBreaker circuitBreaker;
    private final OutboxMetrics outboxMetrics;
    private final OutboxTracing outboxTracing;
    private final int batchSize;
    private final long sendTimeoutSeconds;

    public OutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            CircuitBreakerFactory<?, ?> circuitBreakerFactory,
            OutboxMetrics outboxMetrics,
            OutboxTracing outboxTracing,
            @Value("${outbox.publisher.batch-size:20}") int batchSize,
            @Value("${outbox.publisher.send-timeout-seconds:5}") long sendTimeoutSeconds) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.circuitBreaker = circuitBreakerFactory.create(CIRCUIT_BREAKER_NAME);
        this.outboxMetrics = outboxMetrics;
        this.outboxTracing = outboxTracing;
        this.batchSize = batchSize;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
    }

    @Scheduled(fixedDelayString = "${outbox.publisher.fixed-delay-ms:2000}")
    @Transactional
    public void publishPendingEvents() {
        List<OutboxEvent> batch = outboxEventRepository.lockNextBatch(batchSize);
        if (batch.isEmpty()) {
            return;
        }

        for (OutboxEvent event : batch) {
            boolean sent = sendWithCircuitBreaker(event);
            if (sent) {
                markAsSent(event);
            } else {
                // Stop this cycle so we don't keep hitting an unhealthy broker
                // and to preserve ordering for the remaining events in the batch.
                break;
            }
        }
    }

    private boolean sendWithCircuitBreaker(OutboxEvent event) {
        return circuitBreaker.run(
                () -> {
                    sendToKafka(event);
                    return true;
                },
                throwable -> {
                    outboxMetrics.failed(event);
                    log.warn(
                            "Failed to publish outbox event id={} type={} aggregateId={}: {}",
                            event.getId(),
                            event.getEventType(),
                            event.getAggregateId(),
                            throwable.getMessage());
                    return false;
                });
    }

    private void sendToKafka(OutboxEvent event) {
        ProducerRecord<String, String> record = buildRecord(event);
        try {
            outboxTracing.inTraceOf(event, () -> kafkaTemplate.send(record)).get(sendTimeoutSeconds, TimeUnit.SECONDS);
            log.info(
                    "Published outbox event id={} type={} to topic={} key={}",
                    event.getId(),
                    event.getEventType(),
                    ORDER_TOPIC,
                    event.getAggregateId());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Kafka ack", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Kafka did not acknowledge event " + event.getId(), ex);
        }
    }

    private ProducerRecord<String, String> buildRecord(OutboxEvent event) {
        String key = event.getAggregateId().toString();
        ProducerRecord<String, String> record = new ProducerRecord<>(ORDER_TOPIC, key, event.getPayload());

        record.headers().add(HEADER_EVENT_ID, event.getId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(HEADER_EVENT_TYPE, event.getEventType().getBytes(StandardCharsets.UTF_8));

        if (event.getTraceparent() != null && !event.getTraceparent().isBlank()) {
            record.headers().add(HEADER_TRACEPARENT, event.getTraceparent().getBytes(StandardCharsets.UTF_8));
        }

        return record;
    }

    private void markAsSent(OutboxEvent event) {
        event.setStatus(OutboxStatus.SENT);
        event.setSentAt(Instant.now());
        outboxEventRepository.save(event);
        outboxMetrics.published(event);
    }
}
