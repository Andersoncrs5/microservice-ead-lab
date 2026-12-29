package com.lab.eda.inventory.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StockReservedEvent(UUID orderId, BigDecimal total, List<ReservedItem> items, Instant occurredAt) {
    public record ReservedItem(UUID productId, Integer quantity) {}
}
