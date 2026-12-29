package com.lab.eda.inventory.repositories;

import com.lab.eda.inventory.entities.InboxEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InboxEventRepository extends JpaRepository<InboxEvent, UUID> {

    boolean existsByEventId(UUID eventId);
}
