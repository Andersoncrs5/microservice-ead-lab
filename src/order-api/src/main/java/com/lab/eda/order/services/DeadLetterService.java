package com.lab.eda.order.services;

import com.lab.eda.order.dto.response.DeadLetterResponse;
import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.repositories.DeadLetterRepository;
import com.lab.eda.order.shared.exceptions.DeadLetterNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class DeadLetterService {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterService.class);

    private final DeadLetterRepository deadLetterRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final DeadLetterMetrics deadLetterMetrics;
    private final long sendTimeoutSeconds;

    public DeadLetterService(
            DeadLetterRepository deadLetterRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            DeadLetterMetrics deadLetterMetrics,
            @Value("${outbox.publisher.send-timeout-seconds:5}") long sendTimeoutSeconds) {
        this.deadLetterRepository = deadLetterRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.deadLetterMetrics = deadLetterMetrics;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
    }

    @Transactional
    public DeadLetter record(ConsumerRecord<String, String> consumerRecord, String consumerGroup, String error) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (Header header : consumerRecord.headers()) {
            if (header.value() != null) {
                headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8));
            }
        }

        DeadLetter deadLetter = new DeadLetter();
        deadLetter.setTopic(consumerRecord.topic());
        deadLetter.setPartition(consumerRecord.partition());
        deadLetter.setOffset(consumerRecord.offset());
        deadLetter.setKey(consumerRecord.key());
        deadLetter.setPayload(toJson(consumerRecord.value()));
        deadLetter.setHeaders(headers);
        deadLetter.setConsumerGroup(consumerGroup);
        deadLetter.setError(error);
        deadLetter.setAttempts(1);
        deadLetter.setStatus(DeadLetterStatus.PENDING);

        DeadLetter saved = deadLetterRepository.save(deadLetter);
        deadLetterMetrics.recorded(saved);
        log.warn(
                "Saved dead letter id={} topic={} key={} error={}",
                saved.getId(),
                saved.getTopic(),
                saved.getKey(),
                saved.getError());
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<DeadLetterResponse> list(String topic, DeadLetterStatus status, Pageable pageable) {
        boolean hasTopic = topic != null && !topic.isBlank();
        Page<DeadLetter> page;
        if (hasTopic && status != null) {
            page = deadLetterRepository.findByTopicAndStatus(topic, status, pageable);
        } else if (hasTopic) {
            page = deadLetterRepository.findByTopic(topic, pageable);
        } else if (status != null) {
            page = deadLetterRepository.findByStatus(status, pageable);
        } else {
            page = deadLetterRepository.findAll(pageable);
        }
        return page.map(DeadLetterResponse::from);
    }

    @Transactional(readOnly = true)
    public DeadLetterResponse getById(UUID id) {
        DeadLetter deadLetter =
                deadLetterRepository.findById(id).orElseThrow(() -> new DeadLetterNotFoundException(id));
        return DeadLetterResponse.from(deadLetter);
    }

    @Transactional
    public DeadLetterResponse reprocess(UUID id) {
        DeadLetter deadLetter =
                deadLetterRepository.findById(id).orElseThrow(() -> new DeadLetterNotFoundException(id));

        ProducerRecord<String, String> producerRecord =
                new ProducerRecord<>(deadLetter.getTopic(), deadLetter.getKey(), fromJson(deadLetter.getPayload()));

        if (deadLetter.getHeaders() != null) {
            deadLetter.getHeaders().forEach((k, v) -> {
                if (v != null) {
                    producerRecord.headers().add(k, v.getBytes(StandardCharsets.UTF_8));
                }
            });
        }

        deadLetter.setAttempts(deadLetter.getAttempts() + 1);
        try {
            kafkaTemplate.send(producerRecord).get(sendTimeoutSeconds, TimeUnit.SECONDS);
            deadLetter.setStatus(DeadLetterStatus.REPROCESSED);
            log.info("Reprocessed dead letter id={} topic={} key={}", id, deadLetter.getTopic(), deadLetter.getKey());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            deadLetter.setError("Interrupted while reprocessing: " + ex.getMessage());
            throw new IllegalStateException("Interrupted while reprocessing dead letter " + id, ex);
        } catch (ExecutionException | TimeoutException ex) {
            deadLetter.setError("Reprocess failed: " + ex.getMessage());
            deadLetterRepository.save(deadLetter);
            throw new IllegalStateException("Failed to reprocess dead letter " + id, ex);
        }

        return DeadLetterResponse.from(deadLetterRepository.save(deadLetter));
    }

    @Transactional
    public DeadLetterResponse discard(UUID id) {
        DeadLetter deadLetter =
                deadLetterRepository.findById(id).orElseThrow(() -> new DeadLetterNotFoundException(id));
        deadLetter.setStatus(DeadLetterStatus.DISCARDED);
        return DeadLetterResponse.from(deadLetterRepository.save(deadLetter));
    }

    /** The payload column is jsonb, so a body that is not valid JSON is kept as a JSON string. */
    private String toJson(String body) {
        if (body == null) {
            return "{}";
        }
        try {
            // An empty body parses to a missing node, but jsonb does not accept it.
            return objectMapper.readTree(body).isMissingNode() ? objectMapper.writeValueAsString(body) : body;
        } catch (JacksonException ex) {
            return objectMapper.writeValueAsString(body);
        }
    }

    /** Reverts {@link #toJson}: events are always JSON objects, so a JSON string is a body that was wrapped. */
    private String fromJson(String payload) {
        JsonNode node = objectMapper.readTree(payload);
        return node.isString() ? node.asString() : payload;
    }
}
