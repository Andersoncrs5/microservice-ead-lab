package com.lab.eda.order.services;

import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.repositories.DeadLetterRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Dead letters by origin, and how many still need someone to act on them. */
@Component
public class DeadLetterMetrics {

    private final DeadLetterRepository deadLetterRepository;
    private final MeterRegistry meterRegistry;
    private final AtomicLong pending = new AtomicLong();

    public DeadLetterMetrics(DeadLetterRepository deadLetterRepository, MeterRegistry meterRegistry) {
        this.deadLetterRepository = deadLetterRepository;
        this.meterRegistry = meterRegistry;
        Gauge.builder("dead.letters.pending", pending, AtomicLong::get)
                .description("Dead letters neither reprocessed nor discarded")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${outbox.metrics.fixed-delay-ms:5000}")
    public void refresh() {
        pending.set(deadLetterRepository.countByStatus(DeadLetterStatus.PENDING));
    }

    void recorded(DeadLetter deadLetter) {
        Counter.builder("dead.letters.recorded")
                .description("Events a consumer gave up on")
                .tag("origin_topic", deadLetter.getTopic())
                .tag("consumer_group", deadLetter.getConsumerGroup())
                .register(meterRegistry)
                .increment();
    }
}
