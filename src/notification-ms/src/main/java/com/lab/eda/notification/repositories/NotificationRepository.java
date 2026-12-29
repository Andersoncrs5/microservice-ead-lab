package com.lab.eda.notification.repositories;

import com.lab.eda.notification.entities.Notification;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByOrderId(UUID orderId);
}
