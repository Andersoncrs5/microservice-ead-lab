package com.lab.eda.order.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.repositories.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

@ExtendWith(MockitoExtension.class)
@DisplayName("OutboxPublisher")
class OutboxPublisherTest {

    private static final int BATCH_SIZE = 20;
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private CircuitBreakerFactory<?, ?> circuitBreakerFactory;

    @Captor
    private ArgumentCaptor<ProducerRecord<String, String>> sentRecord;

    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        when(circuitBreakerFactory.create("outbox-kafka-publisher")).thenReturn(new ClosedCircuitBreaker());
        publisher = new OutboxPublisher(
                outboxEventRepository,
                kafkaTemplate,
                circuitBreakerFactory,
                new OutboxMetrics(outboxEventRepository, registry),
                new OutboxTracing(Tracer.NOOP, Propagator.NOOP),
                BATCH_SIZE,
                5);
        lenient().when(kafkaTemplate.send(anyRecord())).thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void doesNothingWhenThereAreNoPendingEvents() {
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of());

        publisher.publishPendingEvents();

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void publishesTheEventKeyedByAggregateIdWithItsHeaders() {
        OutboxEvent event = pendingEvent(TRACEPARENT);
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(event));

        publisher.publishPendingEvents();

        verify(kafkaTemplate).send(sentRecord.capture());
        ProducerRecord<String, String> sent = sentRecord.getValue();
        assertThat(sent.topic()).isEqualTo("order-events");
        assertThat(sent.key()).isEqualTo(event.getAggregateId().toString());
        assertThat(sent.value()).isEqualTo(event.getPayload());
        assertThat(sent.headers())
                .extracting(Header::key, header -> new String(header.value(), StandardCharsets.UTF_8))
                .containsExactlyInAnyOrder(
                        tuple("eventId", event.getId().toString()),
                        tuple("eventType", "OrderCreated"),
                        tuple("traceparent", TRACEPARENT));
    }

    @Test
    void marksTheEventAsSentAfterTheBrokerAck() {
        OutboxEvent event = pendingEvent(null);
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(event));

        publisher.publishPendingEvents();

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.SENT);
        assertThat(event.getSentAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
        verify(outboxEventRepository).save(event);
        assertThat(registry.get("outbox.publish.delay")
                        .tag("event_type", event.getEventType())
                        .timer()
                        .totalTime(TimeUnit.SECONDS))
                .isBetween(3.0, 10.0);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void leavesOutTheTraceparentHeaderWhenThereIsNoTrace(String traceparent) {
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(pendingEvent(traceparent)));

        publisher.publishPendingEvents();

        verify(kafkaTemplate).send(sentRecord.capture());
        assertThat(sentRecord.getValue().headers())
                .extracting(Header::key)
                .containsExactlyInAnyOrder("eventId", "eventType");
    }

    @Test
    void publishesTheWholeBatchInOrder() {
        List<OutboxEvent> batch = List.of(pendingEvent(null), pendingEvent(null), pendingEvent(null));
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(batch);

        publisher.publishPendingEvents();

        verify(kafkaTemplate, times(3)).send(sentRecord.capture());
        assertThat(sentRecord.getAllValues())
                .extracting(ProducerRecord::key)
                .containsExactlyElementsOf(batch.stream()
                        .map(event -> event.getAggregateId().toString())
                        .toList());
        assertThat(batch).extracting(OutboxEvent::getStatus).containsOnly(OutboxStatus.SENT);
    }

    @Test
    void stopsAtTheFirstFailureAndLeavesTheRestPending() {
        OutboxEvent first = pendingEvent(null);
        OutboxEvent failing = pendingEvent(null);
        OutboxEvent last = pendingEvent(null);
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(first, failing, last));
        CompletableFuture<SendResult<String, String>> acked = CompletableFuture.completedFuture(null);
        when(kafkaTemplate.send(anyRecord()))
                .thenReturn(acked)
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        publisher.publishPendingEvents();

        verify(kafkaTemplate, times(2)).send(anyRecord());
        assertThat(List.of(first, failing, last))
                .extracting(OutboxEvent::getStatus)
                .containsExactly(OutboxStatus.SENT, OutboxStatus.PENDING, OutboxStatus.PENDING);
        assertThat(failing.getSentAt()).isNull();
        assertThat(registry.get("outbox.publish.failures").counter().count()).isOne();
    }

    @Test
    void keepsTheEventPendingWhenTheAckTakesTooLong() {
        OutboxPublisher impatient = new OutboxPublisher(
                outboxEventRepository,
                kafkaTemplate,
                circuitBreakerFactory,
                new OutboxMetrics(outboxEventRepository, registry),
                new OutboxTracing(Tracer.NOOP, Propagator.NOOP),
                BATCH_SIZE,
                0);
        OutboxEvent event = pendingEvent(null);
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(event));
        when(kafkaTemplate.send(anyRecord())).thenReturn(new CompletableFuture<>());

        impatient.publishPendingEvents();

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void keepsTheEventPendingAndTheInterruptFlagWhenInterrupted() {
        OutboxEvent event = pendingEvent(null);
        when(outboxEventRepository.lockNextBatch(BATCH_SIZE)).thenReturn(List.of(event));
        when(kafkaTemplate.send(anyRecord())).thenReturn(new CompletableFuture<>());

        Thread.currentThread().interrupt();
        publisher.publishPendingEvents();

        assertThat(Thread.interrupted()).as("interrupt flag").isTrue();
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    private static ProducerRecord<String, String> anyRecord() {
        return any();
    }

    private static OutboxEvent pendingEvent(String traceparent) {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setAggregateType("Order");
        event.setAggregateId(UUID.randomUUID());
        event.setEventType("OrderCreated");
        event.setPayload("{\"orderId\":\"" + event.getAggregateId() + "\"}");
        event.setTraceparent(traceparent);
        event.setCreatedAt(Instant.now().minusSeconds(3));
        return event;
    }

    /** Runs the call and uses the fallback on failure, like a closed circuit breaker. */
    private static final class ClosedCircuitBreaker implements CircuitBreaker {

        @Override
        public <T> T run(Supplier<T> toRun, Function<Throwable, T> fallback) {
            try {
                return toRun.get();
            } catch (RuntimeException ex) {
                return fallback.apply(ex);
            }
        }
    }
}
