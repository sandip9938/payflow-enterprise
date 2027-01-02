package com.payflow.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.payment.config.FeeProperties;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class FeePolicyServiceTest {

    @Test
    void returnsZeroWhenConfiguredFeeIsZero() {
        FeePolicyService service = new FeePolicyService(new FeeProperties(BigDecimal.ZERO, BigDecimal.ZERO, null));
        assertThat(service.calculateP2pFee(new BigDecimal("100.00"))).isEqualByComparingTo("0.0000");
        assertThat(service.calculateP2pFee(new BigDecimal("100.00")).scale()).isEqualTo(4);
    }

    @Test
    void calculatesPercentagePlusFlatFeeWithHalfUpRoundingAndOptionalCap() {
        FeePolicyService percentOnly = new FeePolicyService(
                new FeeProperties(new BigDecimal("2.00"), BigDecimal.ZERO, null));
        assertThat(percentOnly.calculateP2pFee(new BigDecimal("100.00"))).isEqualByComparingTo("2.0000");
        assertThat(percentOnly.calculateP2pFee(new BigDecimal("10.05"))).isEqualByComparingTo("0.2000");
        assertThat(percentOnly.calculateP2pFee(new BigDecimal("1.25"))).isEqualByComparingTo("0.0300");

        FeePolicyService combinedCapped = new FeePolicyService(
                new FeeProperties(new BigDecimal("1.50"), new BigDecimal("5.00"), new BigDecimal("25.00")));
        assertThat(combinedCapped.calculateP2pFee(new BigDecimal("100.00"))).isEqualByComparingTo("6.5000");
        assertThat(combinedCapped.calculateP2pFee(new BigDecimal("5000.00"))).isEqualByComparingTo("25.0000");
    }

    @Test
    void rejectsInvalidFeeConfiguration() {
        assertThatThrownBy(() -> new FeeProperties(new BigDecimal("-0.01"), BigDecimal.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FeeProperties(new BigDecimal("100.01"), BigDecimal.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FeeProperties(BigDecimal.ZERO, new BigDecimal("-1.00"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FeeProperties(BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("-1.00")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
