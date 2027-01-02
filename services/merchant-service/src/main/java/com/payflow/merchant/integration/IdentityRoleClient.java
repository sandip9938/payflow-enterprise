package com.payflow.merchant.integration;

import java.util.UUID;

public interface IdentityRoleClient {

    void grantMerchantRole(UUID userId);
}
