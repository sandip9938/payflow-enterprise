package com.payflow.merchant.repository;

import com.payflow.merchant.domain.MerchantApiKey;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MerchantApiKeyRepository extends JpaRepository<MerchantApiKey, UUID> {

    Optional<MerchantApiKey> findByKeyHash(String keyHash);

    Optional<MerchantApiKey> findByIdAndMerchantId(UUID id, UUID merchantId);

    List<MerchantApiKey> findAllByMerchantIdOrderByCreatedAtDescIdDesc(UUID merchantId);
}
