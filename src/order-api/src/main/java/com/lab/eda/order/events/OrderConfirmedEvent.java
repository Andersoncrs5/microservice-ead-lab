package com.lab.eda.order.events;

import java.time.Instant;
import java.util.UUID;

public record OrderConfirmedEvent(UUID orderId, UUID customerId, Instant occurredAt) {}
