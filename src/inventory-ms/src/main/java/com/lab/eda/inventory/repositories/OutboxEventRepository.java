package com.lab.eda.inventory.repositories;

import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(value = """
                    SELECT * FROM outbox
                    WHERE status = 'PENDING'
                    ORDER BY created_at
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """, nativeQuery = true)
    List<OutboxEvent> lockNextBatch(@Param("batchSize") int batchSize);

    @Modifying
    @Query("DELETE FROM OutboxEvent o WHERE o.status = :status AND o.sentAt < :before")
    int deleteByStatusAndSentAtBefore(@Param("status") OutboxStatus status, @Param("before") Instant before);

    long countByStatus(OutboxStatus status);

    @Query("SELECT MIN(o.createdAt) FROM OutboxEvent o WHERE o.status = :status")
    Optional<Instant> findOldestCreatedAt(@Param("status") OutboxStatus status);
}
