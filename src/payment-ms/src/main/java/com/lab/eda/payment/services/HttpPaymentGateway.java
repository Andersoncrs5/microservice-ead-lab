package com.lab.eda.payment.services;

import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Calls a provider over HTTP. Any answer other than 2xx is an exception, which Resilience4j handles. */
class HttpPaymentGateway implements PaymentGateway {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final RestClient restClient;

    HttpPaymentGateway(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public GatewayDecision authorize(UUID orderId, BigDecimal amount) {
        GatewayDecision decision = restClient
                .post()
                .uri("/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, orderId.toString())
                .body(new PaymentRequest(orderId, amount))
                .retrieve()
                .body(GatewayDecision.class);
        if (decision == null) {
            throw new IllegalStateException("The payment gateway sent an empty answer for order " + orderId);
        }
        return decision;
    }

    @Override
    public void refund(UUID orderId, UUID paymentId, BigDecimal amount) {
        restClient
                .post()
                .uri("/refunds")
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, paymentId.toString())
                .body(new RefundRequest(orderId, paymentId, amount))
                .retrieve()
                .toBodilessEntity();
    }

    record PaymentRequest(UUID orderId, BigDecimal amount) {}

    record RefundRequest(UUID orderId, UUID paymentId, BigDecimal amount) {}
}
