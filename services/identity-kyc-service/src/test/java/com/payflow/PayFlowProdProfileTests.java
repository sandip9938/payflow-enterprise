package com.payflow;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@ActiveProfiles(value = "prod", inheritProfiles = false)
class PayFlowProdProfileTests extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void registerProdTestSecrets(DynamicPropertyRegistry registry) {
        registry.add("JWT_SECRET", () -> "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==");
        registry.add("WALLET_LEDGER_SERVICE_URL", () -> "http://127.0.0.1:8082");
        registry.add("PAYMENT_SERVICE_URL", () -> "http://127.0.0.1:8083");
        registry.add("INTERNAL_SERVICE_TOKEN", () -> "payflow-test-only-internal-service-token");
    }

    @Test
    void prodProfileHidesActuatorHealthDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void prodProfileDoesNotExposeOtherActuatorEndpoints() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/beans"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env").with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/beans").with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
    }
}
