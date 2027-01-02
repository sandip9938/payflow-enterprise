package com.payflow.merchant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class OpenApiSmokeTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void openApiSpecAllowsGetWithOrSecuritySchemesAndRejectsUnauthenticatedPost() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isNotEmpty())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.apiKeyAuth.type").value("apiKey"))
                .andExpect(jsonPath("$.components.securitySchemes.apiKeyAuth.name").value("X-API-Key"))
                .andExpect(jsonPath("$.security.length()").value(2))
                .andExpect(jsonPath("$.security[0].bearerAuth").exists())
                .andExpect(jsonPath("$.security[0].apiKeyAuth").doesNotExist())
                .andExpect(jsonPath("$.security[1].apiKeyAuth").exists())
                .andExpect(jsonPath("$.security[1].bearerAuth").doesNotExist());

        mockMvc.perform(post("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }
}
