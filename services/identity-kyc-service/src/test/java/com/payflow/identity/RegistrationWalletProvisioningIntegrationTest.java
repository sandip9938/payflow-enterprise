package com.payflow.identity;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.identity.integration.WalletProvisioningClient;
import com.payflow.identity.service.UserRegisteredEvent;
import com.payflow.support.AbstractIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureMockMvc
@TestPropertySource(properties = "payflow.wallet-ledger.provisioning-enabled=true")
class RegistrationWalletProvisioningIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private WalletProvisioningClient walletProvisioningClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void registerTriggersDefaultInrWalletProvisioningAfterCommitAndSkipsOnDuplicate() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "email", "wallet.hook@payflow.dev",
                "password", "StrongP@ssword123!",
                "fullName", "Wallet Hook User"
        ));

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        UUID userId = UUID.fromString(json.get("user").get("id").asText());

        verify(walletProvisioningClient).provisionPersonalWallet(eq(userId), eq("INR"));

        // Duplicate registration must fail with 409 and must not invoke provisioning again
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        verifyNoMoreInteractions(walletProvisioningClient);
    }

    @Test
    void invalidRegistrationDoesNotTriggerWalletProvisioning() throws Exception {
        String invalidPayload = objectMapper.writeValueAsString(Map.of(
                "email", "not-an-email",
                "password", "short",
                "fullName", "A"
        ));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest());

        verify(walletProvisioningClient, never()).provisionPersonalWallet(any(), any());
    }

    @Test
    void rolledBackTransactionDoesNotInvokeWalletProvisioning() {
        UUID userId = UUID.randomUUID();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        txTemplate.executeWithoutResult(status -> {
            eventPublisher.publishEvent(new UserRegisteredEvent(userId));
            status.setRollbackOnly();
        });

        verifyNoInteractions(walletProvisioningClient);
    }
}
