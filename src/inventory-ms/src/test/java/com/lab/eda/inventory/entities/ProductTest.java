package com.lab.eda.inventory.entities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Product stock")
class ProductTest {

    @Test
    void startsWithNoStock() {
        assertStock(new Product(), 0, 0);
    }

    @Nested
    class Reserve {

        @Test
        void movesUnitsFromAvailableToReserved() {
            Product product = product(10, 2);

            product.reserve(3);

            assertStock(product, 7, 5);
        }

        @Test
        void canTakeTheLastUnits() {
            Product product = product(3, 0);

            product.reserve(3);

            assertStock(product, 0, 3);
        }

        @Test
        void failsWithoutChangingStockWhenThereIsNotEnough() {
            Product product = product(2, 1);

            assertThatIllegalStateException()
                    .isThrownBy(() -> product.reserve(3))
                    .withMessageContaining("Insufficient available stock")
                    .withMessageContaining(product.getId().toString());
            assertStock(product, 2, 1);
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void rejectsQuantitiesThatAreNotPositive(int quantity) {
            Product product = product(5, 0);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> product.reserve(quantity))
                    .withMessage("Quantity to reserve must be positive");
            assertStock(product, 5, 0);
        }
    }

    @Nested
    class Release {

        @Test
        void movesUnitsBackToAvailable() {
            Product product = product(7, 5);

            product.release(3);

            assertStock(product, 10, 2);
        }

        @Test
        void neverReleasesMoreThanWasReserved() {
            Product product = product(7, 2);

            product.release(5);

            assertStock(product, 9, 0);
        }

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void rejectsQuantitiesThatAreNotPositive(int quantity) {
            Product product = product(5, 5);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> product.release(quantity))
                    .withMessage("Quantity to release must be positive");
            assertStock(product, 5, 5);
        }
    }

    private static void assertStock(Product product, int available, int reserved) {
        assertThat(product)
                .extracting(Product::getAvailableQty, Product::getReservedQty)
                .as("available and reserved quantities")
                .containsExactly(available, reserved);
    }

    private static Product product(int available, int reserved) {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setAvailableQty(available);
        product.setReservedQty(reserved);
        return product;
    }
}
