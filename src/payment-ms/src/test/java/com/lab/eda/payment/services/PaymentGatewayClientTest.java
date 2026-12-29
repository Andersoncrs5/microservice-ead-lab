package com.lab.eda.payment.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("PaymentGatewayClient")
class PaymentGatewayClientTest {

    private final UUID orderId = UUID.randomUUID();
    private final PaymentGatewayClient gateway =
            new PaymentGatewayClient(new SimulatedPaymentGateway(new BigDecimal("100.00")));

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "99.99", "100.00", "100"})
    void approvesAmountsUpToTheLimit(BigDecimal amount) {
        assertThat(gateway.authorize(orderId, amount)).isEqualTo(new GatewayDecision(true, "Approved"));
    }

    @Test
    void refusesAmountsAboveTheLimit() {
        assertThat(gateway.authorize(orderId, new BigDecimal("100.01")))
                .isEqualTo(new GatewayDecision(false, "Amount exceeds gateway limit for order " + orderId));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    void refusesInvalidAmounts(BigDecimal amount) {
        assertThat(gateway.authorize(orderId, amount)).isEqualTo(new GatewayDecision(false, "Invalid payment amount"));
    }

    @Test
    void acceptsAValidRefund() {
        assertThatCode(() -> gateway.refund(orderId, UUID.randomUUID(), BigDecimal.TEN))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1"})
    void rejectsARefundWithAnInvalidAmount(BigDecimal amount) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> gateway.refund(orderId, UUID.randomUUID(), amount))
                .withMessageContaining(orderId.toString());
    }

    @Test
    void rejectsARefundWithoutAPayment() {
        assertThatIllegalArgumentException().isThrownBy(() -> gateway.refund(orderId, null, BigDecimal.TEN));
    }
}
