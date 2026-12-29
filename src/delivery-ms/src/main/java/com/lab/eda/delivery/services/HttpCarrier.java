package com.lab.eda.delivery.services;

import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Calls a carrier over HTTP. Any answer other than 2xx is an exception, which Resilience4j handles. */
class HttpCarrier implements Carrier {

    private final RestClient restClient;

    HttpCarrier(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public CarrierScheduleResult schedule(UUID orderId, String address) {
        CarrierScheduleResult result = restClient
                .post()
                .uri("/shipments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", orderId.toString())
                .body(new ShipmentRequest(orderId, address))
                .retrieve()
                .body(CarrierScheduleResult.class);
        if (result == null) {
            throw new IllegalStateException("The carrier sent an empty answer for order " + orderId);
        }
        return result;
    }

    record ShipmentRequest(UUID orderId, String address) {}
}
