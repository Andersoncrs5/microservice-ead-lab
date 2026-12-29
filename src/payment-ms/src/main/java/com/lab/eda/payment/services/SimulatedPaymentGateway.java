package com.lab.eda.payment.services;

import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import java.math.BigDecimal;
import java.util.UUID;

/** Decides in memory, so the service runs without any provider. */
class SimulatedPaymentGateway implements PaymentGateway {

    private final BigDecimal refusalThreshold;

    SimulatedPaymentGateway(BigDecimal refusalThreshold) {
        this.refusalThreshold = refusalThreshold;
    }

    @Override
    public GatewayDecision authorize(UUID orderId, BigDecimal amount) {
        if (amount.compareTo(refusalThreshold) > 0) {
            return new GatewayDecision(false, "Amount exceeds gateway limit for order " + orderId);
        }
        return new GatewayDecision(true, "Approved");
    }

    @Override
    public void refund(UUID orderId, UUID paymentId, BigDecimal amount) {
        // Always accepted: there is no money to give back.
    }
}
