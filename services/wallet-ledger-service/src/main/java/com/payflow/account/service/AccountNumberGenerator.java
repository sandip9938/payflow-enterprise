package com.payflow.account.service;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Deterministic account number generator guaranteeing stable, human-readable identifiers
 * within the {@code VARCHAR(32)} schema limit.
 *
 * <ul>
 *   <li>Personal wallets: {@code PFW-P-<16-char uppercase SHA-256 hex>}</li>
 *   <li>Merchant wallets: {@code PFW-M-<16-char uppercase SHA-256 hex>}</li>
 *   <li>System accounts: {@code SYS-CLEARING-<CCY>}, {@code SYS-FEE-REVENUE-<CCY>},
 *       {@code SYS-SETTLEMENT-<CCY>} (matching Flyway V4 seeds)</li>
 * </ul>
 */
@Component
public class AccountNumberGenerator {

    private static final int HEX_SUFFIX_LENGTH = 16;
    private static final HexFormat UPPER_HEX = HexFormat.of().withUpperCase();

    /**
     * Generates a deterministic personal wallet account number for {@code (ownerUserId, currency)}.
     */
    public String forPersonalWallet(UUID ownerUserId, String currency) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        String normalizedCurrency = Account.normalizeCurrency(currency);
        return "PFW-P-" + shortSha256("PERSONAL:" + ownerUserId + ":" + normalizedCurrency);
    }

    /**
     * Generates a deterministic merchant wallet account number for {@code (merchantId, currency)}.
     */
    public String forMerchantWallet(UUID merchantId, String currency) {
        Objects.requireNonNull(merchantId, "merchantId must not be null");
        String normalizedCurrency = Account.normalizeCurrency(currency);
        return "PFW-M-" + shortSha256("MERCHANT:" + merchantId + ":" + normalizedCurrency);
    }

    /**
     * Returns the canonical account number for a platform system account and currency.
     */
    public String forSystemAccount(AccountType accountType, String currency) {
        Objects.requireNonNull(accountType, "accountType must not be null");
        String normalizedCurrency = Account.normalizeCurrency(currency);
        return switch (accountType) {
            case SYSTEM_CLEARING -> "SYS-CLEARING-" + normalizedCurrency;
            case SYSTEM_FEE_REVENUE -> "SYS-FEE-REVENUE-" + normalizedCurrency;
            case SYSTEM_SETTLEMENT -> "SYS-SETTLEMENT-" + normalizedCurrency;
            case PERSONAL, MERCHANT -> throw new IllegalArgumentException(
                    "Account type " + accountType + " is not a system account");
        };
    }

    private static String shortSha256(String seed) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(seed.getBytes(StandardCharsets.UTF_8));
            return UPPER_HEX.formatHex(hash).substring(0, HEX_SUFFIX_LENGTH);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }
}
