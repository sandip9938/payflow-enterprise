package com.payflow.merchant.integration;

import java.util.UUID;

public interface MerchantWalletClient {

    UUID provisionMerchantWallet(UUID merchantId, UUID ownerUserId, String currency);
}
