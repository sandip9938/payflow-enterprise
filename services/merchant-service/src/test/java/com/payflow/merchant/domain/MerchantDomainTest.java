package com.payflow.merchant.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.util.HashUtils;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MerchantDomainTest {

    @Test
    void merchantValidatesInvariantsAndRedactsToString() {
        UUID ownerId = UUID.randomUUID();
        Merchant merchant = new Merchant(ownerId, "Acme Corp", "RETAIL", 150, "inr");
        assertThat(merchant.getDefaultCurrency()).isEqualTo("INR");
        assertThat(merchant.getStatus()).isEqualTo(MerchantStatus.ACTIVE);
        assertThat(merchant.getFeeBps()).isEqualTo(150);

        assertThatThrownBy(() -> new Merchant(ownerId, "Acme", "RETAIL", 10_001, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Merchant(ownerId, "Acme", "RETAIL", -1, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Merchant(ownerId, " ", "RETAIL", 150, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void merchantApiKeyChecksUsabilityRevocationAndRedactsHash() {
        String hash = HashUtils.sha256Hex("pf_test_abcd1234_secretvalue");
        Instant now = Instant.parse("2027-01-02T12:00:00Z");
        MerchantApiKey key = new MerchantApiKey(
                UUID.randomUUID(), "pf_test_abcd1234", hash, "Primary server", now.plusSeconds(3600));

        assertThat(key.isUsable(now)).isTrue();
        assertThat(key.isUsable(now.plusSeconds(3600))).isFalse();
        assertThat(key.toString()).doesNotContain(hash);

        key.revoke();
        assertThat(key.isUsable(now)).isFalse();

        assertThatThrownBy(() -> new MerchantApiKey(UUID.randomUUID(), "pf_test_abcd", "not-a-hash", "label", null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
