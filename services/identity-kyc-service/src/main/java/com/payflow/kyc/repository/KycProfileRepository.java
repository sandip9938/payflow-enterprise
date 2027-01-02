package com.payflow.kyc.repository;

import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link KycProfile}.
 */
public interface KycProfileRepository extends JpaRepository<KycProfile, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KycProfile k WHERE k.id = :id")
    Optional<KycProfile> findByIdForUpdate(@Param("id") UUID id);

    Optional<KycProfile> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KycProfile k WHERE k.user.id = :userId")
    Optional<KycProfile> findByUserIdForUpdate(@Param("userId") UUID userId);

    boolean existsByUserId(UUID userId);

    @Query("""
            SELECT k FROM KycProfile k
            WHERE (:status IS NULL OR k.status = :status)
            ORDER BY k.createdAt DESC, k.id DESC
            """)
    Page<KycProfile> findByOptionalStatus(@Param("status") KycStatus status, Pageable pageable);
}
