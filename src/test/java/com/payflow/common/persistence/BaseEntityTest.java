package com.payflow.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import java.lang.reflect.Field;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BaseEntityTest {

    private static final class TestEntity extends BaseEntity {
    }

    @Test
    void onCreatePopulatesCreatedAtAndUpdatedAtWithMatchingUtcInstant() {
        TestEntity entity = new TestEntity();
        Instant before = Instant.now();

        entity.onCreate();

        Instant after = Instant.now();
        assertThat(entity.getCreatedAt()).isNotNull().isBetween(before, after);
        assertThat(entity.getUpdatedAt()).isEqualTo(entity.getCreatedAt());
    }

    @Test
    void onUpdateAdvancesUpdatedAtWithoutChangingCreatedAt() throws InterruptedException {
        TestEntity entity = new TestEntity();
        entity.onCreate();
        Instant initialCreatedAt = entity.getCreatedAt();
        Instant initialUpdatedAt = entity.getUpdatedAt();

        Thread.sleep(5);
        entity.onUpdate();

        assertThat(entity.getCreatedAt()).isEqualTo(initialCreatedAt);
        assertThat(entity.getUpdatedAt()).isAfterOrEqualTo(initialUpdatedAt);
    }

    @Test
    void jpaAnnotationsEnforceNonNullAndImmutableCreatedAt() throws NoSuchFieldException {
        assertThat(BaseEntity.class.isAnnotationPresent(MappedSuperclass.class)).isTrue();

        Field createdAt = BaseEntity.class.getDeclaredField("createdAt");
        Column createdAtColumn = createdAt.getAnnotation(Column.class);
        assertThat(createdAtColumn).isNotNull();
        assertThat(createdAtColumn.name()).isEqualTo("created_at");
        assertThat(createdAtColumn.nullable()).isFalse();
        assertThat(createdAtColumn.updatable()).isFalse();

        Field updatedAt = BaseEntity.class.getDeclaredField("updatedAt");
        Column updatedAtColumn = updatedAt.getAnnotation(Column.class);
        assertThat(updatedAtColumn).isNotNull();
        assertThat(updatedAtColumn.name()).isEqualTo("updated_at");
        assertThat(updatedAtColumn.nullable()).isFalse();
    }
}
