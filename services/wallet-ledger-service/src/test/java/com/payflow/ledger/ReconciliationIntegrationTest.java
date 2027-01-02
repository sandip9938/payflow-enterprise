package com.payflow.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingLeg;
import com.payflow.ledger.service.LedgerService;
import com.payflow.ledger.service.ReconciliationReport;
import com.payflow.ledger.service.ReconciliationReport.DiscrepancyType;
import com.payflow.ledger.service.ReconciliationReport.Status;
import com.payflow.ledger.service.ReconciliationService;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class ReconciliationIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void resetLedgerData() {
        jdbcTemplate.update("DELETE FROM ledger_entries");
        jdbcTemplate.update("DELETE FROM journal_transactions");
        jdbcTemplate.update("DELETE FROM accounts WHERE account_type NOT LIKE 'SYSTEM_%'");
        jdbcTemplate.update("UPDATE accounts SET balance = 0.0000, version = 0 WHERE account_type LIKE 'SYSTEM_%'");
    }

    @Test
    void cleanLedgerReportsHealthyAndEnforcesAdminAuditorRbac() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();

        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");
        Account feeRevenue = accountService.getSystemAccount(AccountType.SYSTEM_FEE_REVENUE, "INR");
        Account alice = accountService.provisionPersonalWallet(aliceId, "INR").account();
        Account bob = accountService.provisionPersonalWallet(bobId, "INR").account();

        ledgerService.post(new LedgerPostingCommand(
                "REC-DEP-1", JournalTxType.DEPOSIT, "INR", "Deposit", null, aliceId,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("500.0000")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("500.0000"))
                )));
        ledgerService.post(new LedgerPostingCommand(
                "REC-TRF-1", JournalTxType.P2P_TRANSFER, "INR", "Transfer with fee", null, aliceId,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("102.0000")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("100.0000")),
                        new LedgerPostingLeg(feeRevenue.getId(), LedgerDirection.CREDIT, new BigDecimal("2.0000"))
                )));

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/admin/reconciliation/run"))
                .andExpect(status().isUnauthorized());

        // USER & MERCHANT -> 403
        for (RoleName role : List.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT)) {
            mockMvc.perform(get("/api/v1/admin/reconciliation/run")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(aliceId, Set.of(role))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        // ADMIN & AUDITOR -> 200 HEALTHY with zero discrepancies
        for (UUID callerId : List.of(adminId, auditorId)) {
            RoleName role = callerId.equals(adminId) ? RoleName.ROLE_ADMIN : RoleName.ROLE_AUDITOR;
            mockMvc.perform(get("/api/v1/admin/reconciliation/run")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(callerId, Set.of(role))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("HEALTHY"))
                    .andExpect(jsonPath("$.currenciesChecked").value(1))
                    .andExpect(jsonPath("$.journalsChecked").value(2))
                    .andExpect(jsonPath("$.discrepancies").isEmpty())
                    .andExpect(jsonPath("$.currencySummaries[0].currency").value("INR"))
                    .andExpect(jsonPath("$.currencySummaries[0].totalDebits").value(602.0))
                    .andExpect(jsonPath("$.currencySummaries[0].totalCredits").value(602.0))
                    .andExpect(jsonPath("$.currencySummaries[0].balanced").value(true));
        }

        reconciliationService.scheduledReconciliation();
    }

    @Test
    void detectsTamperedAccountBalanceAndImbalancedJournal() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");
        Account alice = accountService.provisionPersonalWallet(aliceId, "INR").account();

        ledgerService.post(new LedgerPostingCommand(
                "REC-DEP-DRIFT", JournalTxType.DEPOSIT, "INR", "Deposit", null, aliceId,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("250.0000")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("250.0000"))
                )));

        // Deliberately tamper cached accounts.balance (+50.0000 phantom drift)
        jdbcTemplate.update(
                "UPDATE accounts SET balance = balance + 50.0000 WHERE id = ?", alice.getId());

        mockMvc.perform(get("/api/v1/admin/reconciliation/run")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(adminId, Set.of(RoleName.ROLE_ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISCREPANCIES_FOUND"))
                .andExpect(jsonPath("$.discrepancies.length()").value(1))
                .andExpect(jsonPath("$.discrepancies[0].type").value("ACCOUNT_BALANCE_DRIFT"))
                .andExpect(jsonPath("$.discrepancies[0].entityId").value(alice.getId().toString()))
                .andExpect(jsonPath("$.discrepancies[0].expected").value(250.0))
                .andExpect(jsonPath("$.discrepancies[0].actual").value(300.0))
                .andExpect(jsonPath("$.discrepancies[0].difference").value(50.0));

        // Reset account balance, then inject an imbalanced single-leg journal to prove checks (1) and (2)
        jdbcTemplate.update("UPDATE accounts SET balance = 250.0000 WHERE id = ?", alice.getId());
        UUID badJournalId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO journal_transactions (id, reference_code, tx_type, currency, created_at)
                VALUES (?, 'BAD-JRN-1', 'DEPOSIT', 'INR', ?)
                """,
                badJournalId, Timestamp.from(now));
        jdbcTemplate.update(
                """
                INSERT INTO ledger_entries (id, journal_id, account_id, direction, amount, balance_after, created_at)
                VALUES (?, ?, ?, 'CREDIT', 10.0000, 260.0000, ?)
                """,
                UUID.randomUUID(), badJournalId, alice.getId(), Timestamp.from(now));

        ReconciliationReport report = reconciliationService.reconcile();
        assertThat(report.status()).isEqualTo(Status.DISCREPANCIES_FOUND);
        assertThat(report.discrepancies())
                .extracting(ReconciliationReport.Discrepancy::type)
                .containsExactlyInAnyOrder(
                        DiscrepancyType.CURRENCY_IMBALANCE,
                        DiscrepancyType.JOURNAL_IMBALANCE,
                        DiscrepancyType.ACCOUNT_BALANCE_DRIFT
                );

        reconciliationService.scheduledReconciliation();
    }

    private static String mintToken(UUID userId, Set<RoleName> roles) {
        Instant now = Instant.now();
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_SECRET));
        return Jwts.builder()
                .issuer("payflow-enterprise")
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(15))))
                .claim("roles", roles.stream().map(Enum::name).toList())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}
