package com.payflow.identity.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.payflow.identity.service.UserRegisteredEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith(MockitoExtension.class)
class WalletProvisioningEventListenerTest {

    @Mock
    private WalletProvisioningClient walletProvisioningClient;

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void skipsProvisioningWhenDisabled() {
        WalletLedgerClientProperties props = props(false, "INR");
        List<Long> sleeps = new ArrayList<>();
        WalletProvisioningEventListener listener =
                new WalletProvisioningEventListener(walletProvisioningClient, props, 3, 200L, sleeps::add);

        listener.onUserRegistered(new UserRegisteredEvent(UUID.randomUUID()));

        verifyNoInteractions(walletProvisioningClient);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void callsClientWithDefaultCurrencyWhenEnabled() {
        UUID userId = UUID.randomUUID();
        WalletLedgerClientProperties props = props(true, "INR");
        List<Long> sleeps = new ArrayList<>();
        WalletProvisioningEventListener listener =
                new WalletProvisioningEventListener(walletProvisioningClient, props, 3, 200L, sleeps::add);

        listener.onUserRegistered(new UserRegisteredEvent(userId));

        verify(walletProvisioningClient).provisionPersonalWallet(userId, "INR");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void retriesTransientResourceAccessExceptionAndSucceeds() {
        UUID userId = UUID.randomUUID();
        List<Long> sleeps = new ArrayList<>();
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(
                walletProvisioningClient, props(true, "INR"), 3, 200L, sleeps::add);

        doThrow(new ResourceAccessException("connection timed out"))
                .doNothing()
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();

        verify(walletProvisioningClient, times(2)).provisionPersonalWallet(userId, "INR");
        assertThat(sleeps).containsExactly(200L);
    }

    @Test
    void retriesTransient5xxWithExponentialBackoffAndSucceedsOnFinalAttempt() {
        UUID userId = UUID.randomUUID();
        List<Long> sleeps = new ArrayList<>();
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(
                walletProvisioningClient, props(true, "INR"), 3, 200L, sleeps::add);

        doThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "unavailable"))
                .doThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY, "bad gateway"))
                .doNothing()
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();

        verify(walletProvisioningClient, times(3)).provisionPersonalWallet(userId, "INR");
        assertThat(sleeps).containsExactly(200L, 400L);
    }

    @Test
    void doesNotRetryNonRetryable4xxClientErrorAndDoesNotThrow() {
        UUID userId = UUID.randomUUID();
        List<Long> sleeps = new ArrayList<>();
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(
                walletProvisioningClient, props(true, "INR"), 3, 200L, sleeps::add);

        doThrow(new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "unauthorized"))
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();

        verify(walletProvisioningClient, times(1)).provisionPersonalWallet(userId, "INR");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void catchesExhaustedTransientRetriesWithoutPropagating() {
        UUID userId = UUID.randomUUID();
        List<Long> sleeps = new ArrayList<>();
        WalletLedgerClientProperties props = props(true, "INR");
        WalletProvisioningEventListener listener =
                new WalletProvisioningEventListener(walletProvisioningClient, props, 3, 200L, sleeps::add);

        doThrow(new ResourceAccessException("connection refused"))
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();

        verify(walletProvisioningClient, times(3)).provisionPersonalWallet(userId, "INR");
        assertThat(sleeps).containsExactly(200L, 400L);
        assertThat(props.toString()).doesNotContain("test-token").contains("***REDACTED***");
    }

    @Test
    void restoresInterruptFlagAndStopsRetryingWhenInterruptedDuringBackoff() {
        UUID userId = UUID.randomUUID();
        WalletProvisioningEventListener listener = new WalletProvisioningEventListener(
                walletProvisioningClient,
                props(true, "INR"),
                3,
                200L,
                millis -> {
                    throw new InterruptedException("shutdown");
                });

        doThrow(new ResourceAccessException("temporary failure"))
                .when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(walletProvisioningClient, times(1)).provisionPersonalWallet(userId, "INR");
    }

    @Test
    void defaultConstructorHandlesSuccessWithoutError() {
        UUID userId = UUID.randomUUID();
        doNothing().when(walletProvisioningClient).provisionPersonalWallet(userId, "INR");
        WalletProvisioningEventListener listener =
                new WalletProvisioningEventListener(walletProvisioningClient, props(true, "INR"));

        assertThatCode(() -> listener.onUserRegistered(new UserRegisteredEvent(userId)))
                .doesNotThrowAnyException();
        verify(walletProvisioningClient).provisionPersonalWallet(userId, "INR");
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
