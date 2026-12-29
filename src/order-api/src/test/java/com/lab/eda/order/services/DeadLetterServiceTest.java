package com.lab.eda.order.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.order.dto.response.DeadLetterResponse;
import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.repositories.DeadLetterRepository;
import com.lab.eda.order.shared.exceptions.DeadLetterNotFoundException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("DeadLetterService")
class DeadLetterServiceTest {

    private final UUID id = UUID.randomUUID();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private DeadLetterRepository repository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private DeadLetterService service;

    @BeforeEach
    void setUp() {
        service = new DeadLetterService(
                repository, kafkaTemplate, JsonMapper.shared(), new DeadLetterMetrics(repository, registry), 5);
        lenient().when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Nested
    class Record {

        @Test
        void keepsEverythingNeededToReplayTheMessage() {
            ConsumerRecord<String, String> failed = new ConsumerRecord<>("payment-events", 2, 42L, "key", "{\"a\":1}");
            failed.headers().add("eventId", "id-1".getBytes(StandardCharsets.UTF_8));
            failed.headers().add("empty", null);

            DeadLetter saved = service.record(failed, "delivery-ms-group", "boom");

            verify(repository).save(saved);
            assertThat(saved)
                    .extracting(
                            DeadLetter::getTopic,
                            DeadLetter::getPartition,
                            DeadLetter::getOffset,
                            DeadLetter::getKey,
                            DeadLetter::getPayload,
                            DeadLetter::getConsumerGroup,
                            DeadLetter::getError,
                            DeadLetter::getAttempts,
                            DeadLetter::getStatus)
                    .containsExactly(
                            "payment-events",
                            2,
                            42L,
                            "key",
                            "{\"a\":1}",
                            "delivery-ms-group",
                            "boom",
                            1,
                            DeadLetterStatus.PENDING);
            assertThat(saved.getHeaders()).containsExactly(entry("eventId", "id-1"));
            assertThat(registry.get("dead.letters.recorded")
                            .tags("origin_topic", "payment-events", "consumer_group", "delivery-ms-group")
                            .counter()
                            .count())
                    .isOne();
        }

        @Test
        void storesAnEmptyObjectWhenTheMessageHasNoBody() {
            DeadLetter saved = service.record(
                    new ConsumerRecord<>("payment-events", 0, 0L, "key", null), "delivery-ms-group", "boom");

            assertThat(saved.getPayload()).isEqualTo("{}");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "", "  ", "{\"a\":"})
    void aBodyThatIsNotJsonIsStoredAsJsonAndSentBackUnchanged(String body) {
        DeadLetter saved =
                service.record(new ConsumerRecord<>("payment-events", 0, 0L, "key", body), "delivery-ms-group", "boom");
        saved.setId(id);
        stored(saved);
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.captor();
        when(kafkaTemplate.send(sent.capture())).thenReturn(CompletableFuture.completedFuture(null));

        service.reprocess(id);

        assertThat(JsonMapper.shared().readTree(saved.getPayload()).asString()).isEqualTo(body);
        assertThat(sent.getValue().value()).isEqualTo(body);
    }

    @Test
    void metricsShowHowManyDeadLettersArePending() {
        when(repository.countByStatus(DeadLetterStatus.PENDING)).thenReturn(4L);

        SimpleMeterRegistry ownRegistry = new SimpleMeterRegistry();
        new DeadLetterMetrics(repository, ownRegistry).refresh();

        assertThat(ownRegistry.get("dead.letters.pending").gauge().value()).isEqualTo(4);
    }

    @Nested
    class ListDeadLetters {

        private final Pageable pageable = PageRequest.of(0, 10);
        private final Page<DeadLetter> page = new PageImpl<>(List.of(deadLetter()));

        @Test
        void filtersByTopicAndStatus() {
            when(repository.findByTopicAndStatus("payment-events", DeadLetterStatus.PENDING, pageable))
                    .thenReturn(page);

            assertThat(service.list("payment-events", DeadLetterStatus.PENDING, pageable))
                    .extracting(DeadLetterResponse::id)
                    .containsExactly(id);
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"", " "})
        void filtersOnlyByStatusWhenThereIsNoTopic(String topic) {
            when(repository.findByStatus(DeadLetterStatus.DISCARDED, pageable)).thenReturn(page);

            assertThat(service.list(topic, DeadLetterStatus.DISCARDED, pageable))
                    .hasSize(1);
        }

        @Test
        void filtersOnlyByTopicWhenThereIsNoStatus() {
            when(repository.findByTopic("payment-events", pageable)).thenReturn(page);

            assertThat(service.list("payment-events", null, pageable))
                    .extracting(DeadLetterResponse::id)
                    .containsExactly(id);
        }

        @Test
        void returnsEverythingWithoutFilters() {
            when(repository.findAll(pageable)).thenReturn(page);

            assertThat(service.list(null, null, pageable)).hasSize(1);
        }
    }

    @Nested
    class Reprocess {

        @Test
        void sendsTheOriginalMessageBackToItsTopic() {
            stored(deadLetter());
            when(kafkaTemplate.send(anyRecord())).thenReturn(CompletableFuture.completedFuture(null));

            DeadLetterResponse response = service.reprocess(id);

            assertThat(response)
                    .extracting(DeadLetterResponse::status, DeadLetterResponse::attempts)
                    .containsExactly(DeadLetterStatus.REPROCESSED, 2);
            ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.captor();
            verify(kafkaTemplate).send(sent.capture());
            assertThat(sent.getValue())
                    .extracting(ProducerRecord::topic, ProducerRecord::key, ProducerRecord::value)
                    .containsExactly("payment-events", "key", "{\"a\":1}");
            assertThat(sent.getValue().headers())
                    .extracting(Header::key, header -> new String(header.value(), StandardCharsets.UTF_8))
                    .containsExactly(tuple("eventId", "id-1"));
        }

        @Test
        void worksForAMessageWithoutHeaders() {
            DeadLetter withoutHeaders = deadLetter();
            withoutHeaders.setHeaders(null);
            stored(withoutHeaders);
            when(kafkaTemplate.send(anyRecord())).thenReturn(CompletableFuture.completedFuture(null));

            assertThat(service.reprocess(id).status()).isEqualTo(DeadLetterStatus.REPROCESSED);
        }

        @Test
        void staysPendingWhenKafkaRejectsTheMessage() {
            DeadLetter deadLetter = stored(deadLetter());
            when(kafkaTemplate.send(anyRecord()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

            assertThatIllegalStateException()
                    .isThrownBy(() -> service.reprocess(id))
                    .withMessage("Failed to reprocess dead letter " + id)
                    .withRootCauseInstanceOf(IllegalStateException.class);

            assertThat(deadLetter.getStatus()).isEqualTo(DeadLetterStatus.PENDING);
            assertThat(deadLetter.getError()).startsWith("Reprocess failed:").contains("broker down");
        }

        @Test
        void staysPendingWhenKafkaTakesTooLong() {
            service = new DeadLetterService(
                    repository, kafkaTemplate, JsonMapper.shared(), new DeadLetterMetrics(repository, registry), 0);
            DeadLetter deadLetter = stored(deadLetter());
            when(kafkaTemplate.send(anyRecord())).thenReturn(new CompletableFuture<>());

            assertThatIllegalStateException()
                    .isThrownBy(() -> service.reprocess(id))
                    .withCauseInstanceOf(TimeoutException.class);

            assertThat(deadLetter.getStatus()).isEqualTo(DeadLetterStatus.PENDING);
        }

        @Test
        void keepsTheInterruptFlagWhenInterrupted() {
            DeadLetter deadLetter = stored(deadLetter());
            when(kafkaTemplate.send(anyRecord())).thenReturn(new CompletableFuture<>());
            Thread.currentThread().interrupt();

            assertThatIllegalStateException()
                    .isThrownBy(() -> service.reprocess(id))
                    .withCauseInstanceOf(InterruptedException.class);

            assertThat(Thread.interrupted()).as("interrupt flag").isTrue();
            assertThat(deadLetter.getStatus()).isEqualTo(DeadLetterStatus.PENDING);
        }

        private static ProducerRecord<String, String> anyRecord() {
            return any();
        }
    }

    @Test
    void discardMarksTheDeadLetterWithoutSendingIt() {
        stored(deadLetter());

        assertThat(service.discard(id).status()).isEqualTo(DeadLetterStatus.DISCARDED);
        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void getByIdReturnsTheDeadLetter() {
        stored(deadLetter());

        assertThat(service.getById(id))
                .extracting(DeadLetterResponse::id, DeadLetterResponse::topic, DeadLetterResponse::payload)
                .containsExactly(id, "payment-events", "{\"a\":1}");
    }

    @ParameterizedTest
    @MethodSource("operationsOnOneDeadLetter")
    void failsWhenTheDeadLetterDoesNotExist(Consumer<DeadLetterServiceTest> operation) {
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> operation.accept(this))
                .isInstanceOf(DeadLetterNotFoundException.class)
                .hasMessage("Dead letter not found: " + id);
        verifyNoInteractions(kafkaTemplate);
        verifyNoMoreInteractions(repository);
    }

    static Stream<Named<Consumer<DeadLetterServiceTest>>> operationsOnOneDeadLetter() {
        return Stream.of(
                Named.of("getById", test -> test.service.getById(test.id)),
                Named.of("reprocess", test -> test.service.reprocess(test.id)),
                Named.of("discard", test -> test.service.discard(test.id)));
    }

    private DeadLetter stored(DeadLetter deadLetter) {
        when(repository.findById(id)).thenReturn(Optional.of(deadLetter));
        return deadLetter;
    }

    private DeadLetter deadLetter() {
        DeadLetter deadLetter = new DeadLetter();
        deadLetter.setId(id);
        deadLetter.setTopic("payment-events");
        deadLetter.setPartition(0);
        deadLetter.setOffset(7L);
        deadLetter.setKey("key");
        deadLetter.setPayload("{\"a\":1}");
        deadLetter.setHeaders(Map.of("eventId", "id-1"));
        deadLetter.setAttempts(1);
        return deadLetter;
    }
}
