package com.lab.eda.order.config;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

/** Retries a failed event and then hands it to the dead-letters topic, which order-api stores (ADR-0014). */
@Configuration
public class KafkaErrorHandlingConfig {

    public static final String DEAD_LETTER_TOPIC = "dead-letters";
    public static final String HEADER_ERROR = "deadLetterError";

    private static final int ANY_PARTITION = -1;
    private static final long FIRST_RETRY_MS = 1_000;
    private static final double BACKOFF_MULTIPLIER = 2;
    private static final int MAX_RETRIES = 3;

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer =
                new DeadLetterPublishingRecoverer(kafkaTemplate, (record, ex) -> destinationOf(record.topic()));
        recoverer.setHeadersFunction((record, ex) -> errorHeader(ex));

        ExponentialBackOff backOff = new ExponentialBackOff(FIRST_RETRY_MS, BACKOFF_MULTIPLIER);
        backOff.setMaxAttempts(MAX_RETRIES);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, backOff);
        // The same bytes will fail the same way: do not hold the partition for them.
        errorHandler.addNotRetryableExceptions(IllegalArgumentException.class, JacksonException.class);
        return errorHandler;
    }

    /** A dead letter that cannot be stored is only logged; publishing it again would loop forever. */
    private static TopicPartition destinationOf(String topic) {
        return DEAD_LETTER_TOPIC.equals(topic) ? null : new TopicPartition(DEAD_LETTER_TOPIC, ANY_PARTITION);
    }

    private static Headers errorHeader(Exception ex) {
        return new RecordHeaders()
                .add(
                        HEADER_ERROR,
                        String.valueOf(NestedExceptionUtils.getMostSpecificCause(ex)
                                        .getMessage())
                                .getBytes(StandardCharsets.UTF_8));
    }
}
