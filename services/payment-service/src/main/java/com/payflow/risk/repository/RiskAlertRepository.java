package com.payflow.risk.repository;

import com.payflow.risk.domain.RiskAlert;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RiskAlertRepository extends JpaRepository<RiskAlert, UUID>, JpaSpecificationExecutor<RiskAlert> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM RiskAlert a WHERE a.id = :id")
    Optional<RiskAlert> findByIdForUpdate(@Param("id") UUID id);

    long countByUserIdAndRuleCodeAndCreatedAtAfter(UUID userId, String ruleCode, Instant since);
}
