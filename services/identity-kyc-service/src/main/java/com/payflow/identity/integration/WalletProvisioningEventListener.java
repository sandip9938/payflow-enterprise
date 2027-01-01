package com.payflow.identity.integration;

import com.payflow.identity.service.UserRegisteredEvent;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Triggers idempotent personal wallet provisioning in {@code wallet-ledger-service}
 * strictly after the user registration transaction commits.
 *
 * <p>Executing after commit guarantees no HikariCP connection is held during remote HTTP I/O
 * and no wallet is created when registration rolls back.</p>
 */
@Component
public class WalletProvisioningEventListener {

    private static final Logger log = LoggerFactory.getLogger(WalletProvisioningEventListener.class);

    private final WalletProvisioningClient walletProvisioningClient;
    private final WalletLedgerClientProperties properties;

    public WalletProvisioningEventListener(
            WalletProvisioningClient walletProvisioningClient,
            WalletLedgerClientProperties properties
    ) {
        this.walletProvisioningClient = Objects.requireNonNull(
                walletProvisioningClient, "walletProvisioningClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserRegistered(UserRegisteredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (!properties.provisioningEnabled()) {
            log.debug("Personal wallet auto-provisioning disabled [userId={}]", event.userId());
            return;
        }
        try {
            walletProvisioningClient.provisionPersonalWallet(event.userId(), properties.defaultCurrency());
            log.info("Provisioned default personal wallet [userId={}, currency={}]",
                    event.userId(), properties.defaultCurrency());
        } catch (RuntimeException ex) {
            // Registration has already committed; provisioning endpoint is idempotent for retry/outbox recovery.
            log.error("Failed to auto-provision personal wallet after registration [userId={}, reason={}]",
                    event.userId(), ex.getMessage());
        }
    }
}
