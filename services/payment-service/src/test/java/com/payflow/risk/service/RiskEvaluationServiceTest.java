package com.payflow.risk.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.risk.config.RiskProperties;
import com.payflow.risk.domain.RiskAlert;
import com.payflow.risk.domain.RiskAlertStatus;
import com.payflow.risk.domain.RiskSeverity;
import com.payflow.risk.repository.RiskAlertRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class RiskEvaluationServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RiskAlertRepository riskAlertRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private RiskEvaluationService serviceWith(boolean blockOnBurst) {
        RiskProperties props = new RiskProperties(Duration.ofHours(24), 5, Duration.ofSeconds(60), blockOnBurst);
        return new RiskEvaluationService(
                paymentRepository, riskAlertRepository, props, objectMapper, FIXED_CLOCK, new NoOpTransactionManager());
    }

    @Test
    void allowsTransferAtExactDailyCapAndUnderBurstThreshold() {
        UUID userId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        when(paymentRepository.sumOutgoingTransferAmountSince(eq(userId), eq("INR"), eq(NOW.minus(Duration.ofHours(24)))))
                .thenReturn(new BigDecimal("300.0000"));
        when(paymentRepository.countOutgoingTransfersSince(eq(userId), eq(NOW.minus(Duration.ofSeconds(60)))))
                .thenReturn(4L);

        serviceWith(false).evaluatePreTransfer(
                userId, srcId, new BigDecimal("200.0000"), "INR", limits(userId, "500.00"));

        verify(riskAlertRepository, never()).saveAndFlush(any());
    }

    @Test
    void blocksTransferAndCreatesHighSeverityAlertWhenDailyLimitExceeded() {
        UUID userId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        when(paymentRepository.sumOutgoingTransferAmountSince(eq(userId), eq("INR"), eq(NOW.minus(Duration.ofHours(24)))))
                .thenReturn(new BigDecimal("400.0000"));

        assertThatThrownBy(() -> serviceWith(false).evaluatePreTransfer(
                userId, srcId, new BigDecimal("150.0000"), "INR", limits(userId, "500.00")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("DAILY_LIMIT_EXCEEDED");

        ArgumentCaptor<RiskAlert> captor = ArgumentCaptor.forClass(RiskAlert.class);
        verify(riskAlertRepository).saveAndFlush(captor.capture());
        RiskAlert saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getRuleCode()).isEqualTo(RiskEvaluationService.RULE_DAILY_LIMIT_EXCEEDED);
        assertThat(saved.getSeverity()).isEqualTo(RiskSeverity.HIGH);
        assertThat(saved.getStatus()).isEqualTo(RiskAlertStatus.OPEN);
        assertThat(saved.getDetails()).contains("550.0000").contains("500.00");
    }

    @Test
    void burstRuleCreatesMediumAlertAndAllowsOrBlocksPerConfig() {
        UUID userId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        when(paymentRepository.sumOutgoingTransferAmountSince(eq(userId), eq("INR"), any()))
                .thenReturn(BigDecimal.ZERO);
        when(paymentRepository.countOutgoingTransfersSince(eq(userId), eq(NOW.minus(Duration.ofSeconds(60)))))
                .thenReturn(5L);

        // blockOnBurst = false -> creates alert and allows transfer
        serviceWith(false).evaluatePreTransfer(
                userId, srcId, new BigDecimal("10.0000"), "INR", limits(userId, "10000.00"));

        ArgumentCaptor<RiskAlert> captor = ArgumentCaptor.forClass(RiskAlert.class);
        verify(riskAlertRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRuleCode()).isEqualTo(RiskEvaluationService.RULE_VELOCITY_BURST);
        assertThat(captor.getValue().getSeverity()).isEqualTo(RiskSeverity.MEDIUM);

        // blockOnBurst = true -> blocks with 422 VELOCITY_BURST_BLOCKED
        assertThatThrownBy(() -> serviceWith(true).evaluatePreTransfer(
                userId, srcId, new BigDecimal("10.0000"), "INR", limits(userId, "10000.00")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("VELOCITY_BURST_BLOCKED");
    }

    @Test
    void riskAlertDomainRejectsOpenResolutionAndDoubleResolution() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        RiskAlert alert = new RiskAlert(null, userId, "DAILY_LIMIT_EXCEEDED", RiskSeverity.HIGH, "{}", NOW);

        assertThatThrownBy(() -> alert.resolve(RiskAlertStatus.OPEN, adminId, NOW))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_RISK_ALERT_STATUS");

        alert.resolve(RiskAlertStatus.CONFIRMED_FRAUD, adminId, NOW);
        assertThat(alert.getStatus()).isEqualTo(RiskAlertStatus.CONFIRMED_FRAUD);
        assertThat(alert.getReviewedBy()).isEqualTo(adminId);
        assertThat(alert.getReviewedAt()).isEqualTo(NOW);

        assertThatThrownBy(() -> alert.resolve(RiskAlertStatus.RESOLVED_SAFE, adminId, NOW))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("RISK_ALERT_ALREADY_RESOLVED");
    }

    private static KycLimitsSnapshot limits(UUID userId, String dailyCap) {
        return new KycLimitsSnapshot(
                userId, "TIER_0", "UNVERIFIED",
                new BigDecimal("1000.00"), new BigDecimal(dailyCap), new BigDecimal("5000.00"));
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
