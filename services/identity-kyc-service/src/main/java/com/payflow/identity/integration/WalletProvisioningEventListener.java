package com.payflow.identity.integration;

import com.payflow.identity.service.UserRegisteredEvent;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

/**
 * Triggers idempotent personal wallet provisioning in {@code wallet-ledger-service}
 * strictly after the user registration transaction commits.
 *
 * <p>Executing after commit guarantees no HikariCP connection is held during remote HTTP I/O
 * and no wallet is created when registration rolls back. Transient network/5xx errors are
 * retried with bounded exponential backoff; non-retryable 4xx/programming errors fail fast.
 * Registration remains non-fatal if provisioning fails because the user transaction has already
 * committed and the downstream endpoint is idempotent. Durable outbox recovery is deferred to
 * Milestone 5 (not implemented in Issue #10).</p>
 */
@Component
public class WalletProvisioningEventListener {

    static final int DEFAULT_MAX_ATTEMPTS = 3;
    static final long DEFAULT_INITIAL_BACKOFF_MS = 200L;

    private static final Logger log = LoggerFactory.getLogger(WalletProvisioningEventListener.class);

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final WalletProvisioningClient walletProvisioningClient;
    private final WalletLedgerClientProperties properties;
    private final int maxAttempts;
    private final long initialBackoffMs;
    private final Sleeper sleeper;

    @Autowired
    public WalletProvisioningEventListener(
            WalletProvisioningClient walletProvisioningClient,
            WalletLedgerClientProperties properties
    ) {
        this(
                walletProvisioningClient,
                properties,
                DEFAULT_MAX_ATTEMPTS,
                DEFAULT_INITIAL_BACKOFF_MS,
                Thread::sleep
        );
    }

    WalletProvisioningEventListener(
            WalletProvisioningClient walletProvisioningClient,
            WalletLedgerClientProperties properties,
            int maxAttempts,
            long initialBackoffMs,
            Sleeper sleeper
    ) {
        this.walletProvisioningClient = Objects.requireNonNull(
                walletProvisioningClient, "walletProvisioningClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (initialBackoffMs < 0) {
            throw new IllegalArgumentException("initialBackoffMs must not be negative");
        }
        this.maxAttempts = maxAttempts;
        this.initialBackoffMs = initialBackoffMs;
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserRegistered(UserRegisteredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (!properties.provisioningEnabled()) {
            log.debug("Personal wallet auto-provisioning disabled [userId={}]", event.userId());
            return;
        }

        String currency = properties.defaultCurrency();
        long backoffMs = initialBackoffMs;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                walletProvisioningClient.provisionPersonalWallet(event.userId(), currency);
                log.info("Provisioned default personal wallet [userId={}, currency={}, attempts={}]",
                        event.userId(), currency, attempt);
                return;
            } catch (RuntimeException ex) {
                boolean retryable = isTransient(ex);
                boolean hasMoreAttempts = attempt < maxAttempts;

                if (!retryable || !hasMoreAttempts) {
                    log.error(
                            "Failed to auto-provision personal wallet after registration "
                                    + "[userId={}, currency={}, attempts={}, retryable={}, reason={}]",
                            event.userId(), currency, attempt, retryable, safeReason(ex));
                    return;
                }

                log.warn(
                        "Transient wallet provisioning failure; retrying "
                                + "[userId={}, currency={}, attempt={}, maxAttempts={}, backoffMs={}, reason={}]",
                        event.userId(), currency, attempt, maxAttempts, backoffMs, safeReason(ex));

                if (!pauseBeforeRetry(backoffMs, event.userId(), currency, attempt)) {
                    return;
                }
                backoffMs *= 2;
            }
        }
    }

    private boolean pauseBeforeRetry(long backoffMs, Object userId, String currency, int attempt) {
        try {
            sleeper.sleep(backoffMs);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.error(
                    "Interrupted while waiting to retry personal wallet provisioning "
                            + "[userId={}, currency={}, attempts={}, reason=interrupted]",
                    userId, currency, attempt);
            return false;
        }
    }

    private static boolean isTransient(RuntimeException ex) {
        if (ex instanceof ResourceAccessException) {
            return true;
        }
        return ex instanceof HttpStatusCodeException statusEx && statusEx.getStatusCode().is5xxServerError();
    }

    private static String safeReason(Throwable ex) {
        String message = ex.getMessage();
        return (message == null || message.isBlank()) ? ex.getClass().getSimpleName() : message;
    }
}
