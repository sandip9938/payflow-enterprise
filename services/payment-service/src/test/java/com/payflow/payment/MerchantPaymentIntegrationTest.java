package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.payment.config.InternalPaymentWebMvcConfig;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class MerchantPaymentIntegrationTest extends AbstractIntegrationTest {

    private static final String INTERNAL_TOKEN = "payflow-test-only-internal-service-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletLedgerClient walletLedgerClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void collects150BpsMerchantPaymentWithThreeLegJournalAndReplaysIdempotently() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID feeAccountId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(customerWalletId)).thenReturn(new AccountSnapshot(
                customerWalletId, "PFW-CUST", customerId, null, "PERSONAL", "INR",
                new BigDecimal("2000.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-MERC", merchantOwnerId, merchantId, "MERCHANT", "INR",
                new BigDecimal("0.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR")).thenReturn(new AccountSnapshot(
                feeAccountId, "PFW-FEE", null, null, "SYSTEM_FEE_REVENUE", "INR",
                new BigDecimal("0.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenReturn(new JournalPostingResponse(
                        journalId, "PAY-MRC-IT", "MERCHANT_PAYMENT", "INR", now,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), customerWalletId, "DEBIT",
                                        new BigDecimal("1000.0000"), new BigDecimal("1000.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), merchantWalletId, "CREDIT",
                                        new BigDecimal("985.0000"), new BigDecimal("985.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), feeAccountId, "CREDIT",
                                        new BigDecimal("15.0000"), new BigDecimal("15.0000"), now)
                        )));

        String body = """
                {
                  "merchantId": "%s",
                  "merchantOwnerUserId": "%s",
                  "merchantWalletAccountId": "%s",
                  "feeBps": 150,
                  "customerAccountId": "%s",
                  "amount": 1000.00,
                  "currency": "INR",
                  "description": "Order #42"
                }
                """.formatted(merchantId, merchantOwnerId, merchantWalletId, customerWalletId);

        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-pay-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentType").value("MERCHANT_PAYMENT"))
                .andExpect(jsonPath("$.merchantId").value(merchantId.toString()))
                .andExpect(jsonPath("$.amount").value(1000.0))
                .andExpect(jsonPath("$.feeAmount").value(15.0))
                .andExpect(jsonPath("$.netMerchantAmount").value(985.0))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient, times(1)).postJournal(captor.capture());
        List<JournalPostingPayload.Leg> legs = captor.getValue().legs();
        assertThat(legs).hasSize(3);
        assertThat(legs.get(0)).isEqualTo(
                new JournalPostingPayload.Leg(customerWalletId, "DEBIT", new BigDecimal("1000.0000")));
        assertThat(legs.get(1)).isEqualTo(
                new JournalPostingPayload.Leg(merchantWalletId, "CREDIT", new BigDecimal("985.0000")));
        assertThat(legs.get(2)).isEqualTo(
                new JournalPostingPayload.Leg(feeAccountId, "CREDIT", new BigDecimal("15.0000")));

        // Idempotent retry replays cached 201 without posting twice
        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-pay-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.journalId").value(journalId.toString()));

        verify(walletLedgerClient, times(1)).postJournal(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT fee_amount FROM payments", BigDecimal.class))
                .isEqualByComparingTo("15.0000");
    }

    @Test
    void rejectsInvalidInternalTokenInsufficientBalanceAndMerchantWalletMismatch() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        Instant now = Instant.now();

        String body = """
                {
                  "merchantId": "%s",
                  "merchantOwnerUserId": "%s",
                  "merchantWalletAccountId": "%s",
                  "feeBps": 150,
                  "customerAccountId": "%s",
                  "amount": 1000.00,
                  "currency": "INR"
                }
                """.formatted(merchantId, merchantOwnerId, merchantWalletId, customerWalletId);

        // Missing internal token -> 401
        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-unauth")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        // Insufficient customer balance -> 422
        when(walletLedgerClient.getAccount(customerWalletId)).thenReturn(new AccountSnapshot(
                customerWalletId, "PFW-CUST", UUID.randomUUID(), null, "PERSONAL", "INR",
                new BigDecimal("100.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-MERC", merchantOwnerId, merchantId, "MERCHANT", "INR",
                new BigDecimal("0.0000"), "ACTIVE", 0L, now));

        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-insuff")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        // Mismatched merchant wallet -> 403
        when(walletLedgerClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-OTHER", merchantOwnerId, UUID.randomUUID(), "MERCHANT", "INR",
                new BigDecimal("0.0000"), "ACTIVE", 0L, now));

        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-mismatch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MERCHANT_WALLET_MISMATCH"));
    }

    @Test
    void replaysCached422OnInsufficientFundsWithoutCallingLedgerAgain() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(customerWalletId)).thenReturn(new AccountSnapshot(
                customerWalletId, "PFW-CUST", UUID.randomUUID(), null, "PERSONAL", "INR",
                new BigDecimal("50.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-MERC", merchantOwnerId, merchantId, "MERCHANT", "INR",
                new BigDecimal("0.0000"), "ACTIVE", 0L, now));

        String body = """
                {
                  "merchantId": "%s",
                  "merchantOwnerUserId": "%s",
                  "merchantWalletAccountId": "%s",
                  "feeBps": 150,
                  "customerAccountId": "%s",
                  "amount": 1000.00,
                  "currency": "INR"
                }
                """.formatted(merchantId, merchantOwnerId, merchantWalletId, customerWalletId);

        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-replay-422")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        mockMvc.perform(post("/internal/v1/merchant-payments")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, INTERNAL_TOKEN)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "mrc-replay-422")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/insufficient-funds"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.instance").value("/api/v1/merchant-payments"))
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        verify(walletLedgerClient, times(1)).getAccount(customerWalletId);
        verify(walletLedgerClient, times(0)).postJournal(any());
    }
}
