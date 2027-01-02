package com.payflow.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.account.domain.AccountType;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountNumberGeneratorTest {

    private final AccountNumberGenerator generator = new AccountNumberGenerator();

    @Test
    void personalAndMerchantAccountNumbersAreDeterministicAndFitColumnLimit() {
        UUID ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID merchantId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        String p1 = generator.forPersonalWallet(ownerId, "inr");
        String p2 = generator.forPersonalWallet(ownerId, "INR");
        String pUsd = generator.forPersonalWallet(ownerId, "USD");

        assertThat(p1).isEqualTo(p2);
        assertThat(p1).matches("^PFW-P-[0-9A-F]{16}$");
        assertThat(p1.length()).isLessThanOrEqualTo(32);
        assertThat(p1).isNotEqualTo(pUsd);

        String m1 = generator.forMerchantWallet(merchantId, "INR");
        String m2 = generator.forMerchantWallet(merchantId, "inr");
        assertThat(m1).isEqualTo(m2);
        assertThat(m1).matches("^PFW-M-[0-9A-F]{16}$");
        assertThat(m1).isNotEqualTo(p1);
    }

    @Test
    void systemAccountNumbersMatchSeededV4Values() {
        assertThat(generator.forSystemAccount(AccountType.SYSTEM_CLEARING, "inr"))
                .isEqualTo("SYS-CLEARING-INR");
        assertThat(generator.forSystemAccount(AccountType.SYSTEM_FEE_REVENUE, "INR"))
                .isEqualTo("SYS-FEE-REVENUE-INR");
        assertThat(generator.forSystemAccount(AccountType.SYSTEM_SETTLEMENT, "INR"))
                .isEqualTo("SYS-SETTLEMENT-INR");

        assertThatThrownBy(() -> generator.forSystemAccount(AccountType.PERSONAL, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.forSystemAccount(AccountType.MERCHANT, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
