package com.lab.eda.delivery.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/** Uses the HTTP carrier when delivery.carrier.url is set (ADR-0016) and the simulated one otherwise. */
@Configuration
class CarrierConfig {

    @Bean
    Carrier carrier(RestClient.Builder restClientBuilder, @Value("${delivery.carrier.url:}") String url) {
        return StringUtils.hasText(url)
                ? new HttpCarrier(restClientBuilder.baseUrl(url).build())
                : new SimulatedCarrier();
    }
}
