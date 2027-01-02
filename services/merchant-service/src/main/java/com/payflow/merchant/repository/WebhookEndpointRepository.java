package com.payflow.merchant.repository;

import com.payflow.merchant.domain.WebhookEndpoint;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {

    List<WebhookEndpoint> findAllByMerchantIdOrderByCreatedAtDescIdDesc(UUID merchantId);
}
