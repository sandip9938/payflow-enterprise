package com.payflow.merchant.repository;

import com.payflow.merchant.domain.SettlementPayout;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
}
