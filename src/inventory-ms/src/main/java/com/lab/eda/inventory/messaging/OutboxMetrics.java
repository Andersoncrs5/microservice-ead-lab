package com.lab.eda.inventory.messaging;

import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.repositories.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** How far behind the outbox is, and how long events wait in it before they reach Kafka. */
@Component
public class OutboxMetrics {

    private final OutboxEventRepository outboxEventRepository;
    private final MeterRegistry meterRegistry;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestPendingSeconds = new AtomicLong();

    public OutboxMetrics(OutboxEventRepository outboxEventRepository, MeterRegistry meterRegistry) {
        this.outboxEventRepository = outboxEventRepository;
        this.meterRegistry = meterRegistry;
        Gauge.builder("outbox.pending", pending, AtomicLong::get)
                .description("Events waiting to be published")
                .register(meterRegistry);
        Gauge.builder("outbox.oldest.pending.age", oldestPendingSeconds, AtomicLong::get)
                .description("Age of the oldest event waiting to be published")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    /** Runs on a schedule and not on each scrape, so a slow database cannot make the scrape time out. */
    @Scheduled(fixedDelayString = "${outbox.metrics.fixed-delay-ms:5000}")
    public void refresh() {
        pending.set(outboxEventRepository.countByStatus(OutboxStatus.PENDING));
        oldestPendingSeconds.set(outboxEventRepository
                .findOldestCreatedAt(OutboxStatus.PENDING)
                .map(createdAt -> Duration.between(createdAt, Instant.now()).toSeconds())
                .orElse(0L));
    }

    void published(OutboxEvent event) {
        Timer.builder("outbox.publish.delay")
                .description("Time between writing an event to the outbox and the broker's ack")
                .tag("event_type", event.getEventType())
                .register(meterRegistry)
                .record(Duration.between(event.getCreatedAt(), event.getSentAt()));
    }

    void failed(OutboxEvent event) {
        Counter.builder("outbox.publish.failures")
                .description("Failed attempts to publish an event")
                .tag("event_type", event.getEventType())
                .register(meterRegistry)
                .increment();
    }
}
