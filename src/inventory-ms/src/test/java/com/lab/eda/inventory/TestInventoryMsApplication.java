package com.lab.eda.inventory;

import org.springframework.boot.SpringApplication;

public class TestInventoryMsApplication {

    public static void main(String[] args) {
        SpringApplication.from(InventoryMsApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
