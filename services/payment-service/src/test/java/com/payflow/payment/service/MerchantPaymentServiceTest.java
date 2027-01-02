package com.payflow.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MerchantPaymentServiceTest {

    @Test
    void calculatesBasisPointFeesWithHalfEvenRounding() {
        // 150 bps (1.50%) on 1000.00 -> 15.0000 fee, 985.0000 net
        BigDecimal fee150 = MerchantPaymentService.calculateBasisPointFee(new BigDecimal("1000.00"), 150);
        assertThat(fee150).isEqualByComparingTo("15.0000");
        assertThat(fee150.scale()).isEqualTo(4);
        assertThat(new BigDecimal("1000.0000").subtract(fee150)).isEqualByComparingTo("985.0000");

        // Zero fee
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("250.00"), 0))
                .isEqualByComparingTo("0.0000");

        // Banker's rounding (ROUND_HALF_EVEN) midpoint cases:
        // 1.00 * 50 / 10000 = 0.005 -> rounds to even 0.00
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("1.00"), 50))
                .isEqualByComparingTo("0.0000");
        // 3.00 * 50 / 10000 = 0.015 -> rounds to even 0.02
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("3.00"), 50))
                .isEqualByComparingTo("0.0200");
        // 5.00 * 50 / 10000 = 0.025 -> rounds to even 0.02
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("5.00"), 50))
                .isEqualByComparingTo("0.0200");
        // 100.00 * 275 / 10000 = 2.7500
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("100.00"), 275))
                .isEqualByComparingTo("2.7500");
    }

    @Test
    void rejectsInvalidAmountOrFeeBps() {
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(BigDecimal.ZERO, 150))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(new BigDecimal("10.00"), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(new BigDecimal("10.00"), 10_001))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
