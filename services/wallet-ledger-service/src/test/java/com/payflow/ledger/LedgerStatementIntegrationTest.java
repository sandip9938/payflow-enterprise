package com.payflow.ledger;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingLeg;
import com.payflow.ledger.service.LedgerPostingResult;
import com.payflow.ledger.service.LedgerService;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class LedgerStatementIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM ledger_entries");
        jdbcTemplate.update("DELETE FROM journal_transactions");
        jdbcTemplate.update("DELETE FROM accounts WHERE account_type NOT LIKE 'SYSTEM_%'");
        jdbcTemplate.update("UPDATE accounts SET status = 'ACTIVE', balance = 0.0000, version = 0 WHERE account_type LIKE 'SYSTEM_%'");
    }

    @Test
    void returnsChronologicalPaginatedStatementWithFiltersAndSizeCap() throws Exception {
        UUID aliceOwner = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceOwner, "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");
        Account fee = accountService.getSystemAccount(AccountType.SYSTEM_FEE_REVENUE, "INR");

        // 1. Deposit 500.00 at T1
        LedgerPostingResult dep = ledgerService.post(new LedgerPostingCommand(
                "STMT-DEP-1", JournalTxType.DEPOSIT, "INR", "Initial funding", null, aliceOwner,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("500.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("500.00"))
                )));
        // 2. Multi-leg P2P transfer with fee (Alice DEBIT 102 -> 398) at T2
        LedgerPostingResult p2p = ledgerService.post(new LedgerPostingCommand(
                "STMT-P2P-1", JournalTxType.P2P_TRANSFER, "INR", "Pay Bob", null, aliceOwner,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("102.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(fee.getId(), LedgerDirection.CREDIT, new BigDecimal("2.00"))
                )));
        // 3. Two debits from Alice in ONE journal (398 -> 368 -> 348) at T3
        LedgerPostingResult multi = ledgerService.post(new LedgerPostingCommand(
                "STMT-MULTI-1", JournalTxType.P2P_TRANSFER, "INR", "Split debit", null, aliceOwner,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("30.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("20.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("50.00"))
                )));

        // Pin distinct timestamps so date range filtering is 100% deterministic
        Instant t1 = Instant.parse("2027-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2027-01-01T11:00:00Z");
        Instant t3a = Instant.parse("2027-01-01T12:00:00.000000Z");
        Instant t3b = Instant.parse("2027-01-01T12:00:00.000001Z");

        jdbcTemplate.update("UPDATE ledger_entries SET created_at = ? WHERE journal_id = ?",
                java.sql.Timestamp.from(t1), dep.journal().getId());
        jdbcTemplate.update("UPDATE ledger_entries SET created_at = ? WHERE journal_id = ?",
                java.sql.Timestamp.from(t2), p2p.journal().getId());
        jdbcTemplate.update("""
                UPDATE ledger_entries SET created_at = ?
                WHERE journal_id = ? AND account_id = ? AND balance_after = 368.0000
                """, java.sql.Timestamp.from(t3a), multi.journal().getId(), alice.getId());
        jdbcTemplate.update("""
                UPDATE ledger_entries SET created_at = ?
                WHERE journal_id = ? AND account_id = ? AND balance_after = 348.0000
                """, java.sql.Timestamp.from(t3b), multi.journal().getId(), alice.getId());

        String aliceToken = mintToken(aliceOwner, Set.of(RoleName.ROLE_USER));
        String url = "/api/v1/accounts/" + alice.getId() + "/ledger";

        // Page 0, size 2 (newest first: 348, 368)
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].referenceCode").value("STMT-MULTI-1"))
                .andExpect(jsonPath("$.content[0].txType").value("P2P_TRANSFER"))
                .andExpect(jsonPath("$.content[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.content[0].amount").value(20.0))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(348.0))
                .andExpect(jsonPath("$.content[1].referenceCode").value("STMT-MULTI-1"))
                .andExpect(jsonPath("$.content[1].amount").value(30.0))
                .andExpect(jsonPath("$.content[1].balanceAfter").value(368.0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(false))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.hasPrevious").value(false));

        // Page 1, size 2 (398, 500)
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].referenceCode").value("STMT-P2P-1"))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(398.0))
                .andExpect(jsonPath("$.content[1].referenceCode").value("STMT-DEP-1"))
                .andExpect(jsonPath("$.content[1].txType").value("DEPOSIT"))
                .andExpect(jsonPath("$.content[1].direction").value("CREDIT"))
                .andExpect(jsonPath("$.content[1].balanceAfter").value(500.0))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.hasPrevious").value(true));

        // Size > 100 is cleanly capped to 100
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(4));

        // Direction filter: CREDIT only
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("direction", "CREDIT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].referenceCode").value("STMT-DEP-1"));

        // Direction filter: DEBIT only
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("direction", "DEBIT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));

        // Date range: from + to (inclusive) -> only T2
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("from", t2.toString())
                        .param("to", t2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].referenceCode").value("STMT-P2P-1"));

        // Date range: from only -> T2, T3a, T3b
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("from", t2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));

        // Date range: to only -> T1, T2
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("to", t2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // Invalid date range: from > to -> 422
        mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("from", t3b.toString())
                        .param("to", t1.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        // Cross-user request to Bob's wallet returns 403
        mockMvc.perform(get("/api/v1/accounts/" + bob.getId() + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));
    }

    @Test
    void enforcesAuthOwnershipAndAdminAuditorAccessOnLedgerStatements() throws Exception {
        UUID aliceOwner = UUID.randomUUID();
        UUID bobOwner = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceOwner, "INR").account();
        Account bob = accountService.provisionPersonalWallet(bobOwner, "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "AUTH-DEP-1", JournalTxType.DEPOSIT, "INR", "Funding", null, aliceOwner,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("50.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("50.00"))
                )));

        String aliceUrl = "/api/v1/accounts/" + alice.getId() + "/ledger";

        // Unauthenticated -> 401 with correlation ID
        mockMvc.perform(get(aliceUrl)
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-ledger-unauth"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-ledger-unauth"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value("corr-ledger-unauth"));

        // Bob & Merchant cannot view Alice's statement (403)
        for (String token : List.of(
                mintToken(bobOwner, Set.of(RoleName.ROLE_USER)),
                mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_MERCHANT)))) {
            mockMvc.perform(get(aliceUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));
        }

        // Regular user cannot view system account statement (403)
        mockMvc.perform(get("/api/v1/accounts/" + clearing.getId() + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(aliceOwner, Set.of(RoleName.ROLE_USER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // ADMIN and AUDITOR can view Alice's and SYSTEM_CLEARING statements
        for (String privileged : List.of(
                mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN)),
                mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_AUDITOR)))) {
            mockMvc.perform(get(aliceUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + privileged))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1));
            mockMvc.perform(get("/api/v1/accounts/" + clearing.getId() + "/ledger")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + privileged))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1));
        }

        // Bob viewing his own empty wallet returns 200 with empty envelope
        mockMvc.perform(get("/api/v1/accounts/" + bob.getId() + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(bobOwner, Set.of(RoleName.ROLE_USER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(true));

        // Missing account returns 404
        mockMvc.perform(get("/api/v1/accounts/" + UUID.randomUUID() + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));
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
