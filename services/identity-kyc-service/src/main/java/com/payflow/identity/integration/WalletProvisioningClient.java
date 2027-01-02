package com.payflow.identity.integration;

import java.util.UUID;

/**
 * Port for provisioning a customer's default personal wallet in {@code wallet-ledger-service}.
 */
public interface WalletProvisioningClient {

    /**
     * Idempotently provisions a personal wallet for the given user and ISO currency code.
     */
    void provisionPersonalWallet(UUID userId, String currency);
}
