package com.lab.eda.delivery.entities;

import com.lab.eda.delivery.entities.enums.DeliveryStatus;
import com.lab.eda.delivery.shared.entities.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;

@Entity
@Table(
        name = "deliveries",
        uniqueConstraints = @UniqueConstraint(name = "uk_deliveries_order_id", columnNames = "order_id"))
public class Delivery extends BaseEntity {

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(nullable = false)
    private String address;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status;

    public void markScheduled() {
        this.status = DeliveryStatus.SCHEDULED;
    }

    public void markShipped() {
        this.status = DeliveryStatus.SHIPPED;
    }

    public void markFailed() {
        this.status = DeliveryStatus.FAILED;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public void setOrderId(UUID orderId) {
        this.orderId = orderId;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public void setStatus(DeliveryStatus status) {
        this.status = status;
    }
}
