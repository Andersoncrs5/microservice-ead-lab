package com.lab.eda.delivery.services;

import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
import java.util.Locale;
import java.util.UUID;

/** Decides in memory, so the service runs without any carrier. */
class SimulatedCarrier implements Carrier {

    @Override
    public CarrierScheduleResult schedule(UUID orderId, String address) {
        String normalized = address.toUpperCase(Locale.ROOT);
        if (normalized.contains("FAIL") || normalized.contains("UNREACHABLE")) {
            return new CarrierScheduleResult(
                    false, "Carrier cannot deliver to address '" + address + "' for order " + orderId);
        }
        return new CarrierScheduleResult(true, "Scheduled");
    }
}
