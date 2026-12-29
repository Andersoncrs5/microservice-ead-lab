package com.lab.eda.order.repositories;

import com.lab.eda.order.entities.DeadLetter;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeadLetterRepository extends JpaRepository<DeadLetter, UUID> {
    Page<DeadLetter> findByTopic(String topic, Pageable pageable);

    Page<DeadLetter> findByStatus(DeadLetterStatus status, Pageable pageable);

    Page<DeadLetter> findByTopicAndStatus(String topic, DeadLetterStatus status, Pageable pageable);

    long countByStatus(DeadLetterStatus status);
}
