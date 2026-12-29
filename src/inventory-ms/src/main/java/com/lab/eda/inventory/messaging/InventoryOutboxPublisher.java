package com.lab.eda.inventory.messaging;

import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.repositories.OutboxEventRepository;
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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class InventoryOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(InventoryOutboxPublisher.class);
    private static final String INVENTORY_TOPIC = "inventory-events";
    private static final String HEADER_EVENT_ID = "eventId";
    private static final String HEADER_EVENT_TYPE = "eventType";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxMetrics outboxMetrics;
    private final OutboxTracing outboxTracing;
    private final int batchSize;
    private final long sendTimeoutSeconds;

    public InventoryOutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            OutboxMetrics outboxMetrics,
            OutboxTracing outboxTracing,
            @Value("${outbox.publisher.batch-size:20}") int batchSize,
            @Value("${outbox.publisher.send-timeout-seconds:5}") long sendTimeoutSeconds) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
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
            if (!sendAndMarkSent(event)) {
                break;
            }
        }
    }

    private boolean sendAndMarkSent(OutboxEvent event) {
        ProducerRecord<String, String> record = buildRecord(event);
        try {
            outboxTracing.inTraceOf(event, () -> kafkaTemplate.send(record)).get(sendTimeoutSeconds, TimeUnit.SECONDS);
            event.setStatus(OutboxStatus.SENT);
            event.setSentAt(Instant.now());
            outboxEventRepository.save(event);
            outboxMetrics.published(event);

            log.info(
                    "Published inventory event id={} type={} to topic={} key={}",
                    event.getId(),
                    event.getEventType(),
                    INVENTORY_TOPIC,
                    event.getAggregateId());

            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing inventory outbox event id={}", event.getId(), ex);
            outboxMetrics.failed(event);
            return false;
        } catch (ExecutionException | TimeoutException ex) {
            log.warn(
                    "Failed to publish inventory outbox event id={} type={}: {}",
                    event.getId(),
                    event.getEventType(),
                    ex.getMessage());
            outboxMetrics.failed(event);
            return false;
        }
    }

    private ProducerRecord<String, String> buildRecord(OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(INVENTORY_TOPIC, event.getAggregateId().toString(), event.getPayload());
        record.headers().add(HEADER_EVENT_ID, event.getId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(HEADER_EVENT_TYPE, event.getEventType().getBytes(StandardCharsets.UTF_8));
        if (event.getTraceparent() != null && !event.getTraceparent().isBlank()) {
            record.headers().add(HEADER_TRACEPARENT, event.getTraceparent().getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }
}
