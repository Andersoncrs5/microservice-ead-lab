package com.lab.eda.notification.shared.entities;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.notification.entities.InboxEvent;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("BaseEntity identity")
class BaseEntityTest {

    @Test
    void entitiesOfTheSameTypeWithTheSameIdAreEqual() {
        UUID id = UUID.randomUUID();

        assertThat(entity(id)).isEqualTo(entity(id)).hasSameHashCodeAs(entity(id));
    }

    @Test
    void entitiesWithDifferentIdsAreNotEqual() {
        assertThat(entity(UUID.randomUUID())).isNotEqualTo(entity(UUID.randomUUID()));
    }

    @Test
    void anUnsavedEntityIsOnlyEqualToItself() {
        InboxEvent unsaved = entity(null);

        assertThat(unsaved).isEqualTo(unsaved).isNotEqualTo(entity(null));
    }

    @Test
    void entitiesOfDifferentTypesAreNotEqualEvenWithTheSameId() {
        UUID id = UUID.randomUUID();
        BaseEntity otherType = new BaseEntity() {};
        otherType.setId(id);

        assertThat(entity(id)).isNotEqualTo(otherType).isNotEqualTo(null);
    }

    @Test
    void hashCodeDoesNotChangeWhenTheIdIsAssigned() {
        InboxEvent entity = entity(null);
        int before = entity.hashCode();

        entity.setId(UUID.randomUUID());

        assertThat(entity.hashCode()).isEqualTo(before);
    }

    private static InboxEvent entity(UUID id) {
        InboxEvent entity = new InboxEvent();
        entity.setId(id);
        return entity;
    }
}
