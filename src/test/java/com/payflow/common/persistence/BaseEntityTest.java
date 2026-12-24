package com.payflow.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import java.lang.reflect.Field;
import java.time.Duration;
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
    void onUpdateAdvancesUpdatedAtWithoutChangingCreatedAt() {
        TestEntity entity = new TestEntity();
        entity.onCreate();
        Instant initialCreatedAt = entity.getCreatedAt();
        Instant initialUpdatedAt = entity.getUpdatedAt();

        awaitClockAdvancePast(initialUpdatedAt);
        entity.onUpdate();

        assertThat(entity.getCreatedAt()).isEqualTo(initialCreatedAt);
        assertThat(entity.getUpdatedAt()).isAfter(initialUpdatedAt);
    }

    @Test
    void lifecycleCallbacksAreAnnotatedWithPrePersistAndPreUpdate() throws NoSuchMethodException {
        assertThat(BaseEntity.class.getDeclaredMethod("onCreate").isAnnotationPresent(PrePersist.class)).isTrue();
        assertThat(BaseEntity.class.getDeclaredMethod("onUpdate").isAnnotationPresent(PreUpdate.class)).isTrue();
    }

    private static void awaitClockAdvancePast(Instant reference) {
        long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
        while (!Instant.now().isAfter(reference)) {
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("System clock did not advance past " + reference + " within 1 second");
            }
            Thread.onSpinWait();
        }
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
