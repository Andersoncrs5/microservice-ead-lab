package com.lab.eda.payment.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lab.eda.payment.services.PaymentGatewayClient.GatewayDecision;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers
@DisplayName("HttpPaymentGateway against WireMock")
class HttpPaymentGatewayIntegrationTest {

    private static final int PORT = 8080;

    /** The same mappings the lab uses, so a change that breaks the contract fails here. */
    @Container
    private static final GenericContainer<?> WIREMOCK = new GenericContainer<>("wiremock/wiremock:3.13.3")
            .withExposedPorts(PORT)
            // WireMock resets the upgrade to HTTP/2 that the JDK client asks for.
            .withCommand("--disable-http2-plain")
            .withCopyFileToContainer(MountableFile.forHostPath("../../infra/wiremock"), "/home/wiremock")
            .waitingFor(Wait.forHttp("/__admin/health").forPort(PORT));

    private final UUID orderId = UUID.randomUUID();
    private final RestClient admin = RestClient.create(url("/__admin"));
    private final HttpPaymentGateway gateway = new HttpPaymentGateway(clientWithTimeout());

    @AfterEach
    void restoreMappings() {
        admin.post().uri("/mappings/reset").retrieve().toBodilessEntity();
    }

    @Test
    void approvesAPayment() {
        assertThat(gateway.authorize(orderId, new BigDecimal("150.00")))
                .isEqualTo(new GatewayDecision(true, "Approved"));
    }

    @Test
    void refusesAPaymentAboveTheLimit() {
        assertThat(gateway.authorize(orderId, new BigDecimal("10000.01")))
                .isEqualTo(new GatewayDecision(false, "Amount exceeds gateway limit"));
    }

    @Test
    void refundsAPayment() {
        UUID paymentId = UUID.randomUUID();

        gateway.refund(orderId, paymentId, BigDecimal.TEN);

        String requests = admin.get().uri("/requests").retrieve().body(String.class);
        assertThat(requests).contains("/refunds", paymentId.toString(), orderId.toString());
    }

    @Test
    void failsWhenTheGatewayAnswersWithAnError() {
        answers("/payments", "{\"status\": 500}");

        assertThatThrownBy(() -> gateway.authorize(orderId, BigDecimal.TEN))
                .isInstanceOf(HttpServerErrorException.InternalServerError.class);
    }

    @Test
    void failsWhenTheGatewayTakesTooLong() {
        answers("/payments", "{\"status\": 200, \"fixedDelayMilliseconds\": 2000}");

        assertThatThrownBy(() -> gateway.authorize(orderId, BigDecimal.TEN))
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void failsWhenTheGatewayAnswersWithoutABody() {
        answers("/payments", "{\"status\": 200}");

        assertThatThrownBy(() -> gateway.authorize(orderId, BigDecimal.TEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(orderId.toString());
    }

    private void answers(String path, String response) {
        admin.post()
                .uri("/mappings")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"priority": 1, "request": {"method": "POST", "urlPath": "%s"}, "response": %s}
                        """.formatted(path, response))
                .retrieve()
                .toBodilessEntity();
    }

    private static String url(String path) {
        return "http://" + WIREMOCK.getHost() + ":" + WIREMOCK.getMappedPort(PORT) + path;
    }

    private static RestClient clientWithTimeout() {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofMillis(500));
        return RestClient.builder()
                .baseUrl(url(""))
                .requestFactory(requestFactory)
                .build();
    }
}
