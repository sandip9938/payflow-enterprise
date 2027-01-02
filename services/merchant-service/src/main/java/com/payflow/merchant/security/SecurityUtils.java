package com.payflow.merchant.security;

import com.payflow.common.exception.ForbiddenOperationException;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static JwtPrincipal getJwtPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof JwtPrincipal principal)) {
            throw new ForbiddenOperationException("FORBIDDEN_OPERATION", "JWT authentication is required.");
        }
        return principal;
    }

    public static UUID getCurrentUserId() {
        return getJwtPrincipal().userId();
    }

    public static Set<RoleName> getCurrentUserRoles() {
        return getJwtPrincipal().roles();
    }

    public static MerchantApiKeyPrincipal getApiKeyPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof MerchantApiKeyPrincipal principal)) {
            throw new ForbiddenOperationException("FORBIDDEN_OPERATION", "Merchant API key authentication is required.");
        }
        return principal;
    }
}
