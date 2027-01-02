package com.payflow.merchant.repository;

import com.payflow.merchant.domain.SettlementPayout;
import com.payflow.merchant.domain.SettlementStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SettlementPayoutRepository extends JpaRepository<SettlementPayout, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SettlementPayout s WHERE s.id = :id")
    Optional<SettlementPayout> findByIdForUpdate(@Param("id") UUID id);

    Optional<SettlementPayout> findByReferenceCode(String referenceCode);

    List<SettlementPayout> findAllByMerchantIdOrderByCreatedAtDescIdDesc(UUID merchantId);

    @Query("""
            SELECT s FROM SettlementPayout s
            WHERE (:status IS NULL OR s.status = :status)
            ORDER BY s.createdAt DESC, s.id DESC
            """)
    Page<SettlementPayout> findByOptionalStatus(@Param("status") SettlementStatus status, Pageable pageable);
}
