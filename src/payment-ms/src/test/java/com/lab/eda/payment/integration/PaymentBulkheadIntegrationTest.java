package com.lab.eda.payment.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lab.eda.payment.services.PaymentGatewayClient;
import com.lab.eda.payment.support.ServiceIntegration;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ServiceIntegration
@DisplayName("Bulkhead of the payment gateway")
class PaymentBulkheadIntegrationTest {

    @Autowired
    private PaymentGatewayClient gatewayClient;

    @Autowired
    private BulkheadRegistry bulkheads;

    @Test
    void rejectsACallWhenEverySlotIsTaken() {
        Bulkhead bulkhead = bulkheads.bulkhead("payment-gateway");
        int taken = 0;
        try {
            while (bulkhead.tryAcquirePermission()) {
                taken++;
            }

            assertThatThrownBy(() -> gatewayClient.authorize(UUID.randomUUID(), BigDecimal.TEN))
                    .isInstanceOf(BulkheadFullException.class);
        } finally {
            for (int i = 0; i < taken; i++) {
                bulkhead.releasePermission();
            }
        }

        assertThat(gatewayClient.authorize(UUID.randomUUID(), BigDecimal.TEN).approved())
                .isTrue();
    }
}
