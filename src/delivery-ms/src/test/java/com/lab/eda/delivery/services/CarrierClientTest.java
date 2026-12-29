package com.lab.eda.delivery.services;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("CarrierClient")
class CarrierClientTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final UUID orderId = UUID.randomUUID();
    private final CarrierClient carrier = new CarrierClient(new SimulatedCarrier());

    @Test
    void schedulesADeliveryToAValidAddress() {
        assertThat(carrier.scheduleDelivery(orderId, "Rua das Flores, 100"))
                .succeedsWithin(TIMEOUT)
                .isEqualTo(new CarrierScheduleResult(true, "Scheduled"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAIL street", "a failing road", "Unreachable island"})
    void refusesAddressesItCannotReach(String address) {
        assertThat(carrier.scheduleDelivery(orderId, address))
                .succeedsWithin(TIMEOUT)
                .isEqualTo(new CarrierScheduleResult(
                        false, "Carrier cannot deliver to address '" + address + "' for order " + orderId));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void refusesAMissingAddress(String address) {
        assertThat(carrier.scheduleDelivery(orderId, address))
                .succeedsWithin(TIMEOUT)
                .isEqualTo(new CarrierScheduleResult(false, "Delivery address is missing for order " + orderId));
    }
}
