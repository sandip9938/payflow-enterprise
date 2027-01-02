package com.payflow.account.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class AccountDomainTest {

    @Test
    void createPersonalInitializesZeroScaleFourBalanceAndActiveStatus() {
        UUID ownerId = UUID.randomUUID();
        Account wallet = Account.createPersonal("PFW-P-0123456789ABCDEF", ownerId, " inr ");

        assertThat(wallet.getAccountNumber()).isEqualTo("PFW-P-0123456789ABCDEF");
        assertThat(wallet.getOwnerUserId()).isEqualTo(ownerId);
        assertThat(wallet.getMerchantId()).isNull();
        assertThat(wallet.getAccountType()).isEqualTo(AccountType.PERSONAL);
        assertThat(wallet.getCurrency()).isEqualTo("INR");
        assertThat(wallet.getBalance()).isEqualByComparingTo("0.0000");
        assertThat(wallet.getBalance().scale()).isEqualTo(4);
        assertThat(wallet.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(wallet.isSystemAccount()).isFalse();
    }

    @Test
    void createMerchantAllowsOptionalOwnerUserId() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Account wallet = Account.createMerchant("PFW-M-ABCDEF0123456789", merchantId, ownerId, "usd");

        assertThat(wallet.getMerchantId()).isEqualTo(merchantId);
        assertThat(wallet.getOwnerUserId()).isEqualTo(ownerId);
        assertThat(wallet.getAccountType()).isEqualTo(AccountType.MERCHANT);
        assertThat(wallet.getCurrency()).isEqualTo("USD");
        assertThat(wallet.getBalance()).isEqualByComparingTo("0.0000");
        assertThat(wallet.isSystemAccount()).isFalse();
    }

    @Test
    void rejectsNegativeBalanceForNonSystemAccountsAndAllowsForSystemAccounts() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        assertThatThrownBy(() -> new Account(
                "PFW-P-NEG", ownerId, null, AccountType.PERSONAL, "INR",
                new BigDecimal("-0.01"), AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("negative");

        assertThatThrownBy(() -> new Account(
                "PFW-M-NEG", null, merchantId, AccountType.MERCHANT, "INR",
                new BigDecimal("-1.00"), AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("negative");

        Account clearing = new Account(
                "SYS-CLEARING-INR", null, null, AccountType.SYSTEM_CLEARING, "INR",
                new BigDecimal("-500.00"), AccountStatus.ACTIVE);
        assertThat(clearing.isSystemAccount()).isTrue();
        assertThat(clearing.getBalance()).isEqualByComparingTo("-500.0000");
    }

    @Test
    void enforcesOwnerShapeAndCurrencyAndAccountNumberInvariants() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> new Account(
                "ACC-1", null, null, AccountType.PERSONAL, "INR", BigDecimal.ZERO, AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Account(
                "ACC-2", id, id, AccountType.PERSONAL, "INR", BigDecimal.ZERO, AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Account(
                "ACC-3", id, null, AccountType.MERCHANT, "INR", BigDecimal.ZERO, AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Account(
                "ACC-4", id, null, AccountType.SYSTEM_CLEARING, "INR", BigDecimal.ZERO, AccountStatus.ACTIVE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Account.normalizeCurrency("IN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Account.normalizeCurrency("12A"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Account.createPersonal("X".repeat(33), id, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void equalsAndHashCodeUsePersistentIdOnly() {
        UUID ownerId = UUID.randomUUID();
        Account a = Account.createPersonal("PFW-P-1111111111111111", ownerId, "INR");
        Account b = Account.createPersonal("PFW-P-1111111111111111", ownerId, "INR");
        assertThat(a).isNotEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());

        UUID entityId = UUID.randomUUID();
        ReflectionTestUtils.setField(a, "id", entityId);
        ReflectionTestUtils.setField(b, "id", entityId);
        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
    }

    @Test
    void systemAccountClassificationMatchesExpectedTypes() {
        assertThat(AccountType.SYSTEM_CLEARING.isSystemAccount()).isTrue();
        assertThat(AccountType.SYSTEM_FEE_REVENUE.isSystemAccount()).isTrue();
        assertThat(AccountType.SYSTEM_SETTLEMENT.isSystemAccount()).isTrue();
        assertThat(AccountType.PERSONAL.isSystemAccount()).isFalse();
        assertThat(AccountType.MERCHANT.isSystemAccount()).isFalse();
    }

    @Test
    void updateStatusEnforcesLifecycleTransitionsAndRejectsClosedOrSameState() {
        Account wallet = Account.createPersonal("PFW-P-STATUS0000000001", UUID.randomUUID(), "INR");
        assertThat(wallet.getStatus()).isEqualTo(AccountStatus.ACTIVE);

        assertThatThrownBy(() -> wallet.updateStatus(AccountStatus.ACTIVE))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("ACTIVE");

        wallet.updateStatus(AccountStatus.FROZEN);
        assertThat(wallet.getStatus()).isEqualTo(AccountStatus.FROZEN);

        assertThatThrownBy(() -> wallet.updateStatus(AccountStatus.FROZEN))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("FROZEN");

        wallet.updateStatus(AccountStatus.ACTIVE);
        assertThat(wallet.getStatus()).isEqualTo(AccountStatus.ACTIVE);

        wallet.updateStatus(AccountStatus.CLOSED);
        assertThat(wallet.getStatus()).isEqualTo(AccountStatus.CLOSED);

        assertThatThrownBy(() -> wallet.updateStatus(AccountStatus.ACTIVE))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("CLOSED");
        assertThatThrownBy(() -> wallet.updateStatus(AccountStatus.FROZEN))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("CLOSED");
        assertThatThrownBy(() -> wallet.updateStatus(AccountStatus.CLOSED))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("CLOSED");
    }

    @Test
    void rejectsClosingNonSystemAccountWithPositiveBalanceWhileAllowingFreeze() {
        Account funded = new Account(
                "PFW-P-FUNDED0000000001",
                UUID.randomUUID(),
                null,
                AccountType.PERSONAL,
                "INR",
                new BigDecimal("10.0000"),
                AccountStatus.ACTIVE
        );

        assertThatThrownBy(() -> funded.updateStatus(AccountStatus.CLOSED))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NON_ZERO_BALANCE");
        assertThat(funded.getStatus()).isEqualTo(AccountStatus.ACTIVE);

        funded.updateStatus(AccountStatus.FROZEN);
        assertThat(funded.getStatus()).isEqualTo(AccountStatus.FROZEN);

        assertThatThrownBy(() -> funded.updateStatus(AccountStatus.CLOSED))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NON_ZERO_BALANCE");
        assertThat(funded.getStatus()).isEqualTo(AccountStatus.FROZEN);
    }

    @Test
    void creditAndDebitApplyLiabilityMathEnforceActiveAndPreventNegativeNonSystemBalances() {
        Account wallet = Account.createPersonal("PFW-P-MATH000000000001", UUID.randomUUID(), "INR");

        assertThat(wallet.credit(new BigDecimal("100.50"))).isEqualByComparingTo("100.5000");
        assertThat(wallet.getBalance()).isEqualByComparingTo("100.5000");
        assertThat(wallet.debit(new BigDecimal("40.25"))).isEqualByComparingTo("60.2500");
        assertThat(wallet.getBalance()).isEqualByComparingTo("60.2500");

        assertThatThrownBy(() -> wallet.debit(new BigDecimal("60.2501")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(wallet.getBalance()).isEqualByComparingTo("60.2500");

        // System account may go negative
        Account clearing = new Account(
                "SYS-CLEARING-INR", null, null, AccountType.SYSTEM_CLEARING, "INR",
                BigDecimal.ZERO, AccountStatus.ACTIVE);
        assertThat(clearing.debit(new BigDecimal("500.00"))).isEqualByComparingTo("-500.0000");

        // Frozen account rejects both credit and debit
        wallet.updateStatus(AccountStatus.FROZEN);
        assertThatThrownBy(() -> wallet.credit(new BigDecimal("1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");
        assertThatThrownBy(() -> wallet.debit(new BigDecimal("1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Precision overflow rejected cleanly
        Account nearMax = new Account(
                "PFW-P-MAX0000000000001", UUID.randomUUID(), null, AccountType.PERSONAL, "INR",
                new BigDecimal("999999999999999.0000"), AccountStatus.ACTIVE);
        assertThatThrownBy(() -> nearMax.credit(new BigDecimal("1.0000")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("BALANCE_OVERFLOW");
    }
}
