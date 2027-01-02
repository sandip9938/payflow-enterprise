package com.payflow.merchant.config;

import com.payflow.merchant.domain.MerchantApiKey;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payflow.merchant")
public record MerchantProperties(
        String defaultCurrency,
        int defaultFeeBps,
        String apiKeyEnvironmentPrefix
) {

    private static final Pattern ISO_CURRENCY = Pattern.compile("^[A-Z]{3}$");

    public MerchantProperties {
        if (defaultCurrency == null || !ISO_CURRENCY.matcher(defaultCurrency).matches()) {
            throw new IllegalArgumentException("payflow.merchant.default-currency must be a 3-letter uppercase ISO code");
        }
        if (defaultFeeBps < 0 || defaultFeeBps > 10_000) {
            throw new IllegalArgumentException("payflow.merchant.default-fee-bps must be between 0 and 10000");
        }
        if (apiKeyEnvironmentPrefix == null || apiKeyEnvironmentPrefix.isBlank()) {
            throw new IllegalArgumentException("payflow.merchant.api-key-environment-prefix must not be blank");
        }
        if (apiKeyEnvironmentPrefix.length() > MerchantApiKey.MAX_PREFIX_LENGTH - 8) {
            throw new IllegalArgumentException("payflow.merchant.api-key-environment-prefix must not exceed 16 characters");
        }
    }
}
