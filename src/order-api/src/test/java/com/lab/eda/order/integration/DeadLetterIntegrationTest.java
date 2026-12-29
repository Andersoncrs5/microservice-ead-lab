package com.lab.eda.order.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.awaitility.Awaitility.await;

import com.lab.eda.order.dto.response.DeadLetterResponse;
import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.repositories.DeadLetterRepository;
import com.lab.eda.order.services.DeadLetterService;
import com.lab.eda.order.support.KafkaProbe;
import com.lab.eda.order.support.ServiceIntegration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Dead letters from storage back to Kafka")
class DeadLetterIntegrationTest {

    private static final String TOPIC = "payment-events";

    private final UUID orderId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private DeadLetterService deadLetterService;

    @Autowired
    private DeadLetterRepository deadLetterRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void storesThePayloadAndHeadersAsJson() {
        UUID id = recordDeadLetter(TOPIC);

        DeadLetter stored = deadLetterRepository.findById(id).orElseThrow();

        assertThat(objectMapper.readTree(stored.getPayload()).path("orderId").asString())
                .isEqualTo(orderId.toString());
        assertThat(stored.getHeaders())
                .containsOnly(entry("eventType", "UnknownEvent"), entry("eventId", eventId.toString()));
        assertThat(stored.getError()).isEqualTo("boom");
        assertThat(stored.getStatus()).isEqualTo(DeadLetterStatus.PENDING);
    }

    @Test
    void anEventThisServiceCannotProcessBecomesADeadLetter() {
        kafka.send("inventory-events", orderId, eventId, "StockRejected", null, "not json");

        DeadLetterResponse stored = awaitDeadLetter();

        assertThat(stored)
                .extracting(
                        DeadLetterResponse::topic,
                        DeadLetterResponse::consumerGroup,
                        DeadLetterResponse::payload,
                        DeadLetterResponse::status)
                .containsExactly("inventory-events", "order-api-group", "\"not json\"", DeadLetterStatus.PENDING);
        assertThat(stored.headers())
                .containsOnly(entry("eventType", "StockRejected"), entry("eventId", eventId.toString()));
        assertThat(stored.error()).isNotBlank();
    }

    private DeadLetterResponse awaitDeadLetter() {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> deadLetterRepository.findAll().stream()
                                .filter(deadLetter -> orderId.toString().equals(deadLetter.getKey()))
                                .map(DeadLetterResponse::from)
                                .findFirst()
                                .orElse(null),
                        Objects::nonNull);
    }

    @Test
    void reprocessSendsTheMessageBackToItsTopic() {
        UUID id = recordDeadLetter(TOPIC);

        MvcTestResult result =
                mvc.post().uri("/dead-letters/{id}/reprocess", id).exchange();

        assertThat(result).hasStatusOk();
        assertThat(body(result))
                .extracting(DeadLetterResponse::status, DeadLetterResponse::attempts)
                .containsExactly(DeadLetterStatus.REPROCESSED, 2);
        ConsumerRecord<String, String> resent = kafka.awaitEvent(TOPIC, orderId, "UnknownEvent");
        assertThat(objectMapper.readTree(resent.value()).path("orderId").asString())
                .isEqualTo(orderId.toString());
    }

    @Test
    void discardKeepsTheDeadLetterButSendsNothing() {
        UUID id = recordDeadLetter(TOPIC);

        assertThat(mvc.post().uri("/dead-letters/{id}/discard", id)).hasStatusOk();

        assertThat(deadLetterRepository.findById(id))
                .get()
                .extracting(DeadLetter::getStatus)
                .isEqualTo(DeadLetterStatus.DISCARDED);
        assertThat(kafka.eventsFor(TOPIC, orderId)).isEmpty();
    }

    @Test
    void listFiltersByTopicAndStatus() {
        String topic = "topic-" + UUID.randomUUID();
        UUID pending = recordDeadLetter(topic);
        UUID discarded = recordDeadLetter(topic);
        recordDeadLetter("another-topic");
        deadLetterService.discard(discarded);

        MvcTestResult result = mvc.get()
                .uri("/dead-letters?topic={topic}&status=PENDING", topic)
                .exchange();

        assertThat(result)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.content[*].id")
                .asArray()
                .containsExactly(pending.toString());
    }

    @Test
    void listFiltersByTopicAlone() {
        String topic = "topic-" + UUID.randomUUID();
        UUID pending = recordDeadLetter(topic);
        UUID discarded = recordDeadLetter(topic);
        recordDeadLetter("another-topic");
        deadLetterService.discard(discarded);

        assertThat(mvc.get().uri("/dead-letters?topic={topic}", topic))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.content[*].id")
                .asArray()
                .containsExactlyInAnyOrder(pending.toString(), discarded.toString());
    }

    @Test
    void answers404ForAnUnknownDeadLetter() {
        assertThat(mvc.post().uri("/dead-letters/{id}/reprocess", UUID.randomUUID()))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    private UUID recordDeadLetter(String topic) {
        ConsumerRecord<String, String> failed =
                new ConsumerRecord<>(topic, 0, 1L, orderId.toString(), "{\"orderId\": \"" + orderId + "\"}");
        failed.headers().add("eventType", "UnknownEvent".getBytes(StandardCharsets.UTF_8));
        failed.headers().add("eventId", eventId.toString().getBytes(StandardCharsets.UTF_8));
        return deadLetterService.record(failed, "delivery-ms-group", "boom").getId();
    }

    private DeadLetterResponse body(MvcTestResult result) {
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), DeadLetterResponse.class);
    }
}
