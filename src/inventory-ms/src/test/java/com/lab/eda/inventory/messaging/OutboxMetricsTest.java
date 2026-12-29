package com.lab.eda.inventory.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.when;

import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.repositories.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("OutboxMetrics")
class OutboxMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private OutboxEventRepository repository;

    private OutboxMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new OutboxMetrics(repository, registry);
    }

    @Test
    void showsHowManyEventsWaitAndForHowLong() {
        when(repository.countByStatus(OutboxStatus.PENDING)).thenReturn(7L);
        when(repository.findOldestCreatedAt(OutboxStatus.PENDING))
                .thenReturn(Optional.of(Instant.now().minusSeconds(90)));

        metrics.refresh();

        assertThat(gauge("outbox.pending")).isEqualTo(7);
        assertThat(gauge("outbox.oldest.pending.age")).isCloseTo(90, within(5.0));
    }

    @Test
    void goesBackToZeroWhenTheOutboxIsEmpty() {
        when(repository.countByStatus(OutboxStatus.PENDING)).thenReturn(1L, 0L);
        when(repository.findOldestCreatedAt(OutboxStatus.PENDING))
                .thenReturn(Optional.of(Instant.now().minusSeconds(90)), Optional.empty());

        metrics.refresh();
        metrics.refresh();

        assertThat(gauge("outbox.pending")).isZero();
        assertThat(gauge("outbox.oldest.pending.age")).isZero();
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }
}
