package com.lab.eda.inventory.repositories;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.support.PostgresTestConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@DataJpaTest
@Import(PostgresTestConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED) // rows must be committed to be seen by a second transaction
@DisplayName("OutboxEventRepository on Postgres")
class OutboxEventRepositoryIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

    @Autowired
    private OutboxEventRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
    }

    @Test
    void locksPendingEventsFromOldestToNewest() {
        UUID newest = savedEvent(OutboxStatus.PENDING, NOW);
        UUID oldest = savedEvent(OutboxStatus.PENDING, NOW.minusSeconds(60));
        UUID middle = savedEvent(OutboxStatus.PENDING, NOW.minusSeconds(30));

        assertThat(lockInNewTransaction(10)).containsExactly(oldest, middle, newest);
    }

    @Test
    void returnsNoMoreThanTheBatchSize() {
        UUID oldest = savedEvent(OutboxStatus.PENDING, NOW.minusSeconds(60));
        savedEvent(OutboxStatus.PENDING, NOW);

        assertThat(lockInNewTransaction(1)).containsExactly(oldest);
    }

    @Test
    void skipsEventsThatAreNotPending() {
        savedEvent(OutboxStatus.SENT, NOW.minusSeconds(60));
        savedEvent(OutboxStatus.FAILED, NOW.minusSeconds(30));
        UUID pending = savedEvent(OutboxStatus.PENDING, NOW);

        assertThat(lockInNewTransaction(10)).containsExactly(pending);
    }

    @Test
    void anotherPublisherSkipsTheEventsAlreadyLocked() {
        UUID first = savedEvent(OutboxStatus.PENDING, NOW.minusSeconds(60));
        UUID second = savedEvent(OutboxStatus.PENDING, NOW);

        newTransaction().executeWithoutResult(status -> {
            assertThat(ids(repository.lockNextBatch(1))).containsExactly(first);
            assertThat(lockInNewTransaction(10)).containsExactly(second);
        });
    }

    @Test
    void findsTheAgeAndSizeOfTheBacklog() {
        savedEvent(OutboxStatus.SENT, NOW.minusSeconds(90));
        savedEvent(OutboxStatus.PENDING, NOW.minusSeconds(60));
        savedEvent(OutboxStatus.PENDING, NOW);

        assertThat(repository.countByStatus(OutboxStatus.PENDING)).isEqualTo(2);
        assertThat(repository.findOldestCreatedAt(OutboxStatus.PENDING)).contains(NOW.minusSeconds(60));
        assertThat(repository.findOldestCreatedAt(OutboxStatus.FAILED)).isEmpty();
    }

    @Test
    void purgesOnlySentEventsOlderThanTheLimit() {
        UUID oldSent = savedEvent(OutboxStatus.SENT, NOW, NOW.minus(Duration.ofDays(8)));
        UUID recentSent = savedEvent(OutboxStatus.SENT, NOW, NOW.minus(Duration.ofDays(1)));
        UUID pending = savedEvent(OutboxStatus.PENDING, NOW.minus(Duration.ofDays(30)));

        Integer deleted = newTransaction()
                .execute(status ->
                        repository.deleteByStatusAndSentAtBefore(OutboxStatus.SENT, NOW.minus(Duration.ofDays(7))));

        assertThat(deleted).isOne();
        assertThat(ids(repository.findAll()))
                .containsExactlyInAnyOrder(recentSent, pending)
                .doesNotContain(oldSent);
    }

    private List<UUID> lockInNewTransaction(int batchSize) {
        return newTransaction().execute(status -> ids(repository.lockNextBatch(batchSize)));
    }

    private TransactionTemplate newTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private UUID savedEvent(OutboxStatus status, Instant createdAt) {
        return savedEvent(status, createdAt, null);
    }

    private UUID savedEvent(OutboxStatus status, Instant createdAt, Instant sentAt) {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType("Inventory");
        event.setAggregateId(UUID.randomUUID());
        event.setEventType("StockReserved");
        event.setPayload("{}");
        event.setStatus(status);
        event.setSentAt(sentAt);
        UUID id = repository.saveAndFlush(event).getId();
        // Hibernate always sets created_at to the current time, so the age is set directly.
        jdbcTemplate.update("UPDATE outbox SET created_at = ? WHERE id = ?", Timestamp.from(createdAt), id);
        return id;
    }

    private static List<UUID> ids(List<OutboxEvent> events) {
        return events.stream().map(OutboxEvent::getId).toList();
    }
}
