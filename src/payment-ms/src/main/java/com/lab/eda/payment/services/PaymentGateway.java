package com.lab.eda.payment.services;

import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import java.math.BigDecimal;
import java.util.UUID;

/** The external payment provider. */
interface PaymentGateway {

    GatewayDecision authorize(UUID orderId, BigDecimal amount);

    void refund(UUID orderId, UUID paymentId, BigDecimal amount);
}
