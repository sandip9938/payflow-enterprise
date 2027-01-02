package com.payflow.identity.api;

import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.RoleRepository;
import com.payflow.identity.repository.UserRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Narrow internal S2S endpoint allowing {@code merchant-service} to grant {@code ROLE_MERCHANT}
 * idempotently during merchant onboarding. Protected by {@code X-Internal-Service-Token} via
 * {@link com.payflow.kyc.config.InternalKycWebMvcConfig}.
 */
@RestController
@RequestMapping("/internal/v1/users")
public class InternalIdentityController {

    private static final Logger log = LoggerFactory.getLogger(InternalIdentityController.class);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    public InternalIdentityController(UserRepository userRepository, RoleRepository roleRepository) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.roleRepository = Objects.requireNonNull(roleRepository, "roleRepository must not be null");
    }

    @PostMapping("/{userId}/roles/merchant")
    @Transactional
    public ResponseEntity<RoleGrantResponse> grantMerchantRole(@PathVariable UUID userId) {
        User user = userRepository.findWithRolesById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "USER_NOT_FOUND",
                        "User " + userId + " was not found."
                ));
        Role merchantRole = roleRepository.findByName(RoleName.ROLE_MERCHANT)
                .orElseThrow(() -> new IllegalStateException("Seeded role ROLE_MERCHANT is missing"));

        boolean alreadyHad = user.getRoles().stream()
                .anyMatch(r -> r.getName() == RoleName.ROLE_MERCHANT);
        if (!alreadyHad) {
            user.addRole(merchantRole);
            userRepository.saveAndFlush(user);
            log.info("Granted ROLE_MERCHANT to user [userId={}]", userId);
        }

        List<String> roles = user.getRoles().stream()
                .map(r -> r.getName().name())
                .sorted()
                .toList();
        return ResponseEntity.ok(new RoleGrantResponse(userId, roles));
    }

    public record RoleGrantResponse(UUID userId, List<String> roles) {
    }
}
