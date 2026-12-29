package com.lab.eda.inventory.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderCreatedEvent(
        UUID orderId,
        UUID customerId,
        BigDecimal total,
        List<Item> items,
        Instant occurredAt
) {
    public record Item(UUID productId, Integer quantity, BigDecimal unitPrice) {}
}