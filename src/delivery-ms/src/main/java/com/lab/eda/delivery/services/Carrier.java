package com.lab.eda.delivery.services;

import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
import java.util.UUID;

/** The external company that delivers the orders. */
interface Carrier {

    CarrierScheduleResult schedule(UUID orderId, String address);
}
