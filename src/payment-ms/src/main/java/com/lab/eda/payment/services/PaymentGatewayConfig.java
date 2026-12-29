package com.lab.eda.payment.services;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/** Uses the HTTP gateway when payment.gateway.url is set (ADR-0016) and the simulated one otherwise. */
@Configuration
class PaymentGatewayConfig {

    @Bean
    PaymentGateway paymentGateway(
            RestClient.Builder restClientBuilder,
            @Value("${payment.gateway.url:}") String url,
            @Value("${payment.gateway.refusal-threshold:10000.00}") BigDecimal refusalThreshold) {
        return StringUtils.hasText(url)
                ? new HttpPaymentGateway(restClientBuilder.baseUrl(url).build())
                : new SimulatedPaymentGateway(refusalThreshold);
    }
}
