package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import java.time.Instant;
import java.util.UUID;

public record MerchantResponse(
        UUID id,
        UUID ownerUserId,
        String businessName,
        String businessCategory,
        int feeBps,
        String defaultCurrency,
        UUID walletAccountId,
        MerchantStatus status,
        Instant createdAt
) {

    public static MerchantResponse from(Merchant merchant) {
        return new MerchantResponse(
                merchant.getId(),
                merchant.getOwnerUserId(),
                merchant.getBusinessName(),
                merchant.getBusinessCategory(),
                merchant.getFeeBps(),
                merchant.getDefaultCurrency(),
                merchant.getWalletAccountId(),
                merchant.getStatus(),
                merchant.getCreatedAt()
        );
    }
}
