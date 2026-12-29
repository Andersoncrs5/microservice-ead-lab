package com.lab.eda.delivery.events;

import java.time.Instant;
import java.util.UUID;

public record DeliveryScheduledEvent(
        UUID orderId, UUID deliveryId, String address, Instant occurredAt) {}