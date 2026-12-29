package com.lab.eda.inventory.events;

import java.time.Instant;
import java.util.UUID;

public record StockRejectedEvent(
        UUID orderId,
        String reason,
        Instant occurredAt
) {}