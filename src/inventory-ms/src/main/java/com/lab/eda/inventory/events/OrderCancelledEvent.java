package com.lab.eda.inventory.events;

import java.time.Instant;
import java.util.UUID;

public record OrderCancelledEvent(UUID orderId, UUID customerId, String reason, Instant occurredAt) {}
