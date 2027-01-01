package com.payflow.identity.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.payflow.identity.service.UserRegisteredEvent;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WalletProvisioningEventListenerTest {

    @Mock
    private WalletProvisioningClient walletProvisioningClient;

    @Test
    void skipsProvisioningWhenDisabled() {
        WalletLedgerClientProperties props = props(false, "INR");
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(walletProvisioningClient, props);

        listener.onUserRegistered(new UserRegisteredEvent(UUID.randomUUID(), "alice@payflow.dev"));

        verifyNoInteractions(walletProvisioningClient);
    }

    @Test
    void callsClientWithDefaultCurrencyWhenEnabled() {
        UUID userId = UUID.randomUUID();
        WalletLedgerClientProperties props = props(true, "INR");
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(walletProvisioningClient, props);

        listener.onUserRegistered(new UserRegisteredEvent(userId, "alice@payflow.dev"));

        verify(walletProvisioningClient).provisionPersonalWallet(userId, "INR");
    }

    @Test
    void catchesDownstreamFailureAfterCommitWithoutPropagating() {
        UUID userId = UUID.randomUUID();
        WalletLedgerClientProperties props = props(true, "INR");
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(walletProvisioningClient, props);
        doThrow(new RuntimeException("connection refused"))
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId, "alice@payflow.dev")))
                .doesNotThrowAnyException();
        assertThat(props.toString()).doesNotContain("test-token").contains("***REDACTED***");
    }

    private static WalletLedgerClientProperties props(boolean enabled, String currency) {
        return new WalletLedgerClientProperties(
                enabled,
                "http://127.0.0.1:8082",
                "test-token",
                currency,
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
    }
}
