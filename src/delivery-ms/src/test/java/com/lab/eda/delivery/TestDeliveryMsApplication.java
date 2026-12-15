package com.lab.eda.delivery;

import org.springframework.boot.SpringApplication;

public class TestDeliveryMsApplication {

    public static void main(String[] args) {
        SpringApplication.from(DeliveryMsApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
