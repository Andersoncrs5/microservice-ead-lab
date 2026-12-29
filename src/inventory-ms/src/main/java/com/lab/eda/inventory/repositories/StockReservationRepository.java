package com.lab.eda.inventory.repositories;

import com.lab.eda.inventory.entities.StockReservation;
import com.lab.eda.inventory.entities.enums.ReservationStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockReservationRepository extends JpaRepository<StockReservation, UUID> {

    List<StockReservation> findByOrderId(UUID orderId);

    List<StockReservation> findByOrderIdAndStatus(UUID orderId, ReservationStatus status);
}
