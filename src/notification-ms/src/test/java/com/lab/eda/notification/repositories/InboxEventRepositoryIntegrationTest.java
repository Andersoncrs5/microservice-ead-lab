package com.lab.eda.notification.repositories;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lab.eda.notification.entities.InboxEvent;
import com.lab.eda.notification.support.PostgresTestConfiguration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
@Import(PostgresTestConfiguration.class)
@DisplayName("InboxEventRepository on Postgres")
class InboxEventRepositoryIntegrationTest {

    @Autowired
    private InboxEventRepository repository;

    @Test
    void knowsWhichEventsWereProcessed() {
        UUID processed = UUID.randomUUID();
        repository.saveAndFlush(inboxEvent(processed));

        assertThat(repository.existsByEventId(processed)).isTrue();
        assertThat(repository.existsByEventId(UUID.randomUUID())).isFalse();
    }

    @Test
    void theDatabaseRejectsTheSameEventTwice() {
        UUID eventId = UUID.randomUUID();
        repository.saveAndFlush(inboxEvent(eventId));

        assertThatThrownBy(() -> repository.saveAndFlush(inboxEvent(eventId)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_inbox_event_id");
    }

    private static InboxEvent inboxEvent(UUID eventId) {
        InboxEvent event = new InboxEvent();
        event.setEventId(eventId);
        event.setEventType("AnyEvent");
        event.setProcessedAt(Instant.now());
        return event;
    }
}
