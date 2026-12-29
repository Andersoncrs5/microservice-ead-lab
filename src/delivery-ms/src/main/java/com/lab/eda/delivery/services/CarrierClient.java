package com.lab.eda.delivery.services;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import io.micrometer.context.ContextSnapshotFactory;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.springframework.stereotype.Component;

/** Protects the calls to the carrier, whichever it is. */
@Component
public class CarrierClient {

    private final ContextSnapshotFactory contextSnapshotFactory =
            ContextSnapshotFactory.builder().build();
    private final Carrier carrier;

    CarrierClient(Carrier carrier) {
        this.carrier = carrier;
    }

    @Retry(name = "delivery-carrier")
    @CircuitBreaker(name = "delivery-carrier")
    @TimeLimiter(name = "delivery-carrier")
    public CompletableFuture<CarrierScheduleResult> scheduleDelivery(UUID orderId, String address) {
        if (address == null || address.isBlank()) {
            return CompletableFuture.completedFuture(
                    new CarrierScheduleResult(false, "Delivery address is missing for order " + orderId));
        }
        // The call may block, so it gets its own thread, which must stay in the trace of the event.
        Executor executor = contextSnapshotFactory.captureAll().wrapExecutor(Thread::startVirtualThread);
        return CompletableFuture.supplyAsync(() -> carrier.schedule(orderId, address), executor);
    }

    public record CarrierScheduleResult(boolean scheduled, String reason) {}
}
