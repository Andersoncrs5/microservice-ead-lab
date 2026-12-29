package com.lab.eda.inventory.services;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.inventory.entities.Product;
import com.lab.eda.inventory.repositories.ProductRepository;
import com.lab.eda.inventory.support.PostgresTestConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(PostgresTestConfiguration.class)
@DisplayName("StockMetrics on Postgres")
class StockMetricsIntegrationTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Autowired
    private ProductRepository repository;

    private StockMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new StockMetrics(repository, registry);
    }

    @Test
    void addsUpTheUnitsOfAllProducts() {
        save(10, 2);
        save(5, 1);

        metrics.refresh();

        assertThat(units("available")).isEqualTo(15);
        assertThat(units("reserved")).isEqualTo(3);
    }

    @Test
    void isZeroWithoutProducts() {
        metrics.refresh();

        assertThat(units("available")).isZero();
        assertThat(units("reserved")).isZero();
    }

    private double units(String state) {
        return registry.get("stock.units").tag("state", state).gauge().value();
    }

    private void save(int available, int reserved) {
        Product product = new Product();
        product.setName("Keyboard");
        product.setAvailableQty(available);
        product.setReservedQty(reserved);
        repository.save(product);
    }
}
