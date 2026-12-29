package com.lab.eda.order.dto.response;

import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.enums.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID customerId,
        OrderStatus status,
        BigDecimal total,
        List<OrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderResponse from(Order order) {
        List<OrderItemResponse> itemResponses =
                order.getItems().stream().map(OrderItemResponse::from).toList();
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getStatus(),
                order.getTotal(),
                itemResponses,
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
