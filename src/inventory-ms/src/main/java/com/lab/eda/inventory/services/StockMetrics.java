package com.lab.eda.inventory.services;

import com.lab.eda.inventory.repositories.ProductRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Units in stock across all products. Reserved units that only grow mean orders are not being released. */
@Component
public class StockMetrics {

    private final ProductRepository productRepository;
    private final AtomicLong available;
    private final AtomicLong reserved;

    public StockMetrics(ProductRepository productRepository, MeterRegistry meterRegistry) {
        this.productRepository = productRepository;
        this.available = gauge("available", meterRegistry);
        this.reserved = gauge("reserved", meterRegistry);
    }

    @Scheduled(fixedDelayString = "${outbox.metrics.fixed-delay-ms:5000}")
    public void refresh() {
        available.set(productRepository.sumAvailable());
        reserved.set(productRepository.sumReserved());
    }

    private static AtomicLong gauge(String state, MeterRegistry meterRegistry) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("stock.units", value, AtomicLong::get)
                .description("Units in stock across all products")
                .tag("state", state)
                .register(meterRegistry);
        return value;
    }
}
