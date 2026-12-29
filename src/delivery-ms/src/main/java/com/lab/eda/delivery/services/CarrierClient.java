package com.lab.eda.delivery.services;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Component;

@Component
public class CarrierClient {

    @Retry(name = "delivery-carrier")
    @CircuitBreaker(name = "delivery-carrier")
    @TimeLimiter(name = "delivery-carrier")
    public CompletableFuture<CarrierScheduleResult> scheduleDelivery(UUID orderId, String address) {
        return CompletableFuture.supplyAsync(() -> evaluateAddress(orderId, address));
    }

    private CarrierScheduleResult evaluateAddress(UUID orderId, String address) {
        if (address == null || address.isBlank()) {
            return new CarrierScheduleResult(false, "Delivery address is missing for order " + orderId);
        }
        String normalized = address.toUpperCase(Locale.ROOT);
        if (normalized.contains("FAIL") || normalized.contains("UNREACHABLE")) {
            return new CarrierScheduleResult(
                    false, "Carrier cannot deliver to address '" + address + "' for order " + orderId);
        }
        return new CarrierScheduleResult(true, "Scheduled");
    }

    public record CarrierScheduleResult(boolean scheduled, String reason) {}
}
