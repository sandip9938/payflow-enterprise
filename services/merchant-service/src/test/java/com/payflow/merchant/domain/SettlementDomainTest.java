package com.payflow.merchant.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementDomainTest {

    @Test
    void enforcesLegalSettlementLifecycleTransitions() {
        UUID adminId = UUID.randomUUID();
        SettlementPayout payout = new SettlementPayout(
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("250.00"), "INR", null);
        assertThat(payout.getStatus()).isEqualTo(SettlementStatus.REQUESTED);

        payout.approve(adminId);
        assertThat(payout.getStatus()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(payout.getReviewedBy()).isEqualTo(adminId);

        assertThatThrownBy(() -> payout.approve(adminId))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_SETTLEMENT_STATUS_TRANSITION");

        payout.markPaid(adminId, "UTR123456");
        assertThat(payout.getStatus()).isEqualTo(SettlementStatus.PAID);
        assertThat(payout.getBankReference()).isEqualTo("UTR123456");

        assertThatThrownBy(() -> payout.reject(adminId))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_SETTLEMENT_STATUS_TRANSITION");
    }
}
