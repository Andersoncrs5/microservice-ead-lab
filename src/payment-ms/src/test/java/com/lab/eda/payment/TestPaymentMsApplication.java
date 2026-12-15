package com.lab.eda.payment;

import org.springframework.boot.SpringApplication;

public class TestPaymentMsApplication {

    public static void main(String[] args) {
        SpringApplication.from(PaymentMsApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
