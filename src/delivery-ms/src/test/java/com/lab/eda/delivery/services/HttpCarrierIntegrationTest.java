package com.lab.eda.delivery.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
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
@DisplayName("HttpCarrier against WireMock")
class HttpCarrierIntegrationTest {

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
    private final HttpCarrier carrier = new HttpCarrier(clientWithTimeout());

    @AfterEach
    void restoreMappings() {
        admin.post().uri("/mappings/reset").retrieve().toBodilessEntity();
    }

    @Test
    void schedulesAShipment() {
        assertThat(carrier.schedule(orderId, "Rua das Flores, 100"))
                .isEqualTo(new CarrierScheduleResult(true, "Scheduled"));
    }

    @Test
    void refusesAnAddressOutOfReach() {
        assertThat(carrier.schedule(orderId, "Unreachable island"))
                .isEqualTo(new CarrierScheduleResult(false, "Carrier cannot deliver to this address"));
    }

    @Test
    void failsWhenTheCarrierAnswersWithAnError() {
        answers("/shipments", "{\"status\": 503}");

        assertThatThrownBy(() -> carrier.schedule(orderId, "Rua das Flores, 100"))
                .isInstanceOf(HttpServerErrorException.ServiceUnavailable.class);
    }

    @Test
    void failsWhenTheCarrierTakesTooLong() {
        answers("/shipments", "{\"status\": 200, \"fixedDelayMilliseconds\": 2000}");

        assertThatThrownBy(() -> carrier.schedule(orderId, "Rua das Flores, 100"))
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void failsWhenTheCarrierAnswersWithoutABody() {
        answers("/shipments", "{\"status\": 200}");

        assertThatThrownBy(() -> carrier.schedule(orderId, "Rua das Flores, 100"))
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
