package com.lab.eda.order.events;

import com.lab.eda.order.entities.Order;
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

    public static OrderCreatedEvent from(Order order) {
        List<Item> eventItems = order.getItems().stream()
                .map(i -> new Item(i.getProductId(), i.getQuantity(), i.getUnitPrice()))
                .toList();
        return new OrderCreatedEvent(
                order.getId(), order.getCustomerId(), order.getTotal(), eventItems, Instant.now());
    }
}