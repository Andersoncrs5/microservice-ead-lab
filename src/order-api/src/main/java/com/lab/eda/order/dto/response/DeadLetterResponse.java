package com.lab.eda.order.dto.response;

import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record DeadLetterResponse(
        UUID id,
        String topic,
        Integer partition,
        Long offset,
        String key,
        String payload,
        Map<String, String> headers,
        String consumerGroup,
        String error,
        Integer attempts,
        DeadLetterStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static DeadLetterResponse from(DeadLetter dl) {
        return new DeadLetterResponse(
                dl.getId(),
                dl.getTopic(),
                dl.getPartition(),
                dl.getOffset(),
                dl.getKey(),
                dl.getPayload(),
                dl.getHeaders(),
                dl.getConsumerGroup(),
                dl.getError(),
                dl.getAttempts(),
                dl.getStatus(),
                dl.getCreatedAt(),
                dl.getUpdatedAt());
    }
}
