package com.payflow.merchant.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.exception.ConflictException;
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

    @Test
    void reversalPendingBlocksApproveAndMarkPaidUntilRejectedClearsFlag() {
        UUID adminId = UUID.randomUUID();
        SettlementPayout payout = new SettlementPayout(
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("100.00"), "INR", null);
        payout.markReversalPending();
        assertThat(payout.isReversalPending()).isTrue();

        assertThatThrownBy(() -> payout.approve(adminId))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("SETTLEMENT_REVERSAL_IN_PROGRESS");

        assertThatThrownBy(() -> payout.markPaid(adminId, "UTR123"))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("SETTLEMENT_REVERSAL_IN_PROGRESS");

        payout.reject(adminId);
        assertThat(payout.getStatus()).isEqualTo(SettlementStatus.REJECTED);
        assertThat(payout.isReversalPending()).isFalse();
    }
}
