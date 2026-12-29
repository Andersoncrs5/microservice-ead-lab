package com.lab.eda.delivery.events;

import java.time.Instant;
import java.util.UUID;

public record DeliveryFailedEvent(
        UUID orderId, UUID deliveryId, String address, String reason, Instant occurredAt) {}