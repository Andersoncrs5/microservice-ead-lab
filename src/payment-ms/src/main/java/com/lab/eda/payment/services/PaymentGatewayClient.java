package com.lab.eda.payment.services;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PaymentGatewayClient {

    private final BigDecimal refusalThreshold;

    public PaymentGatewayClient(
            @Value("${payment.gateway.refusal-threshold:10000.00}") BigDecimal refusalThreshold) {
        this.refusalThreshold = refusalThreshold;
    }

    @Retry(name = "payment-gateway")
    @CircuitBreaker(name = "payment-gateway")
    @Bulkhead(name = "payment-gateway")
    public GatewayDecision authorize(UUID orderId, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return new GatewayDecision(false, "Invalid payment amount");
        }

        if (amount.compareTo(refusalThreshold) > 0) {
            return new GatewayDecision(false, "Amount exceeds gateway limit for order " + orderId);
        }

        return new GatewayDecision(true, "Approved");
    }

    @Retry(name = "payment-gateway")
    @CircuitBreaker(name = "payment-gateway")
    @Bulkhead(name = "payment-gateway")
    public void refund(UUID orderId, UUID paymentId, BigDecimal amount) {
        if (paymentId == null || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Invalid refund parameters for order " + orderId);
        }
    }

    public record GatewayDecision(boolean approved, String reason) {}
}