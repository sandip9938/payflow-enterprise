package com.payflow.merchant.repository;

import com.payflow.merchant.domain.SettlementPayout;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SettlementPayoutRepository extends JpaRepository<SettlementPayout, UUID> {

    List<SettlementPayout> findAllByMerchantIdOrderByCreatedAtDescIdDesc(UUID merchantId);
}
