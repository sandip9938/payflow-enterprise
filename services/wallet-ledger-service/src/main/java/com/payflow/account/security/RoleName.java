package com.payflow.account.security;

/**
 * Platform RBAC role names carried in the {@code roles} claim of PayFlow access JWTs.
 */
public enum RoleName {
    ROLE_USER,
    ROLE_MERCHANT,
    ROLE_ADMIN,
    ROLE_AUDITOR
}
