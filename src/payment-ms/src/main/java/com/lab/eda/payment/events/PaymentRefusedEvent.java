package com.lab.eda.payment.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentRefusedEvent(
        UUID orderId,
        UUID paymentId,
        BigDecimal amount,
        String reason,
        Instant occurredAt
) {}