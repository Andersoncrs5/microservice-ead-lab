package com.lab.eda.payment.repositories;

import com.lab.eda.payment.entities.InboxEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InboxEventRepository extends JpaRepository<InboxEvent, UUID> {

    boolean existsByEventId(UUID eventId);
}
