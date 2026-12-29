package com.lab.eda.order.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.order.support.ServiceIntegration;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;

@ServiceIntegration
@DisplayName("Circuit breaker of the outbox publisher")
class OutboxCircuitBreakerIntegrationTest {

    @Autowired
    private CircuitBreakerFactory<?, ?> circuitBreakerFactory;

    @Test
    void waitsForASendThatTakesMoreThanOneSecond() {
        String result = circuitBreakerFactory
                .create("outbox-kafka-publisher")
                .run(() -> sendIn(Duration.ofMillis(1500)), throwable -> "gave up: " + throwable);

        assertThat(result).isEqualTo("sent");
    }

    @Test
    void givesUpOnASendThatNeverEnds() {
        String result = circuitBreakerFactory
                .create("outbox-kafka-publisher")
                .run(() -> sendIn(Duration.ofSeconds(20)), throwable -> "gave up");

        assertThat(result).isEqualTo("gave up");
    }

    private static String sendIn(Duration duration) {
        try {
            Thread.sleep(duration);
            return "sent";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "interrupted";
        }
    }
}
