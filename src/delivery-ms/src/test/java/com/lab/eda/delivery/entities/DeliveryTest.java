package com.lab.eda.delivery.entities;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.delivery.entities.enums.DeliveryStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Delivery status")
class DeliveryTest {

    private final Delivery delivery = new Delivery();

    @Test
    void canBeScheduled() {
        delivery.markScheduled();

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.SCHEDULED);
    }

    @Test
    void canBeShipped() {
        delivery.markShipped();

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.SHIPPED);
    }

    @Test
    void canFail() {
        delivery.markFailed();

        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
    }
}
