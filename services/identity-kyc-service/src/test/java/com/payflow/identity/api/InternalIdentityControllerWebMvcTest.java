package com.payflow.identity.api;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.RoleRepository;
import com.payflow.identity.repository.UserRepository;
import com.payflow.identity.security.JwtTokenService;
import com.payflow.identity.security.ProblemDetailAccessDeniedHandler;
import com.payflow.identity.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.kyc.config.InternalKycWebMvcConfig;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InternalIdentityController.class)
@ContextConfiguration(classes = {
        InternalIdentityController.class,
        InternalKycWebMvcConfig.class,
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class,
        InternalIdentityControllerWebMvcTest.ClockConfig.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise",
        "payflow.security.jwt.access-token-ttl=PT15M",
        "payflow.wallet-ledger.internal-service-token=payflow-test-internal-token"
})
class InternalIdentityControllerWebMvcTest {

    private static final String TOKEN = "payflow-test-internal-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private RoleRepository roleRepository;

    @Test
    void rejectsMissingTokenWithUnauthorized() throws Exception {
        mockMvc.perform(post("/internal/v1/users/" + UUID.randomUUID() + "/roles/merchant"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));
        verifyNoInteractions(userRepository, roleRepository);
    }

    @Test
    void grantsMerchantRoleIdempotentlyAndReturns404ForMissingUser() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(userRepository.findWithRolesById(missingId)).thenReturn(Optional.empty());

        mockMvc.perform(post("/internal/v1/users/" + missingId + "/roles/merchant")
                        .header(InternalKycWebMvcConfig.INTERNAL_TOKEN_HEADER, TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));

        UUID userId = UUID.randomUUID();
        User user = new User("merchant@payflow.dev", "$2a$10$hashhashhashhashhashhashhashhashhashhashhashhash", "Merchant User");
        ReflectionTestUtils.setField(user, "id", userId);
        Role userRole = new Role(RoleName.ROLE_USER);
        Role merchantRole = new Role(RoleName.ROLE_MERCHANT);
        user.addRole(userRole);

        when(userRepository.findWithRolesById(userId)).thenReturn(Optional.of(user));
        when(roleRepository.findByName(RoleName.ROLE_MERCHANT)).thenReturn(Optional.of(merchantRole));

        mockMvc.perform(post("/internal/v1/users/" + userId + "/roles/merchant")
                        .header(InternalKycWebMvcConfig.INTERNAL_TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_MERCHANT"))
                .andExpect(jsonPath("$.roles[1]").value("ROLE_USER"));
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
