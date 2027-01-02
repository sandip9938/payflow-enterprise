package com.payflow.risk.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.util.MoneyUtils;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.risk.config.RiskProperties;
import com.payflow.risk.domain.RiskAlert;
import com.payflow.risk.domain.RiskSeverity;
import com.payflow.risk.repository.RiskAlertRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Evaluates pre-transfer KYC rolling daily spend caps and rapid burst velocity rules,
 * persisting {@code risk_alerts} in an independent {@code REQUIRES_NEW} transaction so alerts
 * remain durable even when a transfer is rejected.
 */
@Service
@EnableConfigurationProperties(RiskProperties.class)
public class RiskEvaluationService {

    public static final String RULE_DAILY_LIMIT_EXCEEDED = "DAILY_LIMIT_EXCEEDED";
    public static final String RULE_VELOCITY_BURST = "VELOCITY_BURST";

    private static final Logger log = LoggerFactory.getLogger(RiskEvaluationService.class);

    private final PaymentRepository paymentRepository;
    private final RiskAlertRepository riskAlertRepository;
    private final RiskProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate requiresNewTx;

    public RiskEvaluationService(
            PaymentRepository paymentRepository,
            RiskAlertRepository riskAlertRepository,
            RiskProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository must not be null");
        this.riskAlertRepository = Objects.requireNonNull(riskAlertRepository, "riskAlertRepository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.requiresNewTx = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Checks rolling 24h transfer spend against KYC tier {@code maxDailyTransfer} and evaluates
     * the rapid burst velocity rule. Throws {@code 422 DAILY_LIMIT_EXCEEDED} when the daily cap
     * would be breached (and always persists a {@code HIGH} severity {@code risk_alerts} record).
     */
    public void evaluatePreTransfer(
            UUID userId,
            UUID sourceAccountId,
            BigDecimal amount,
            String currency,
            KycLimitsSnapshot limits
    ) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(sourceAccountId, "sourceAccountId must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(currency, "currency must not be null");
        Objects.requireNonNull(limits, "limits must not be null");

        Instant now = Instant.now(clock);

        // Rule 1: Rolling 24-hour daily KYC transfer cap
        if (limits.maxDailyTransfer() != null) {
            Instant dailySince = now.minus(properties.dailyWindow());
            BigDecimal usedInWindow = MoneyUtils.normalize(
                    paymentRepository.sumOutgoingTransferAmountSince(userId, currency, dailySince));
            BigDecimal projectedTotal = MoneyUtils.normalize(usedInWindow.add(amount));
            if (projectedTotal.compareTo(limits.maxDailyTransfer()) > 0) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("sourceAccountId", sourceAccountId.toString());
                details.put("currency", currency);
                details.put("attemptedAmount", amount);
                details.put("usedInWindow", usedInWindow);
                details.put("projectedTotal", projectedTotal);
                details.put("dailyLimit", limits.maxDailyTransfer());
                details.put("kycTier", limits.tier());
                details.put("windowSeconds", properties.dailyWindow().toSeconds());
                recordAlert(null, userId, RULE_DAILY_LIMIT_EXCEEDED, RiskSeverity.HIGH, details, now);
                log.warn("Transfer blocked by daily KYC limit [userId={}, currency={}, tier={}]",
                        userId, currency, limits.tier());
                throw new BusinessRuleException(
                        RULE_DAILY_LIMIT_EXCEEDED,
                        "Daily Transfer Limit Exceeded",
                        "Transfer would exceed your KYC tier rolling daily transfer limit."
                );
            }
        }

        // Rule 2: Rapid burst velocity rule (> burstMaxTransfers within burstWindow)
        Instant burstSince = now.minus(properties.burstWindow());
        long recentTransfers = paymentRepository.countOutgoingTransfersSince(userId, burstSince);
        if (recentTransfers + 1 > properties.burstMaxTransfers()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("sourceAccountId", sourceAccountId.toString());
            details.put("currency", currency);
            details.put("attemptedAmount", amount);
            details.put("recentTransferCount", recentTransfers);
            details.put("threshold", properties.burstMaxTransfers());
            details.put("windowSeconds", properties.burstWindow().toSeconds());
            recordAlert(null, userId, RULE_VELOCITY_BURST, RiskSeverity.MEDIUM, details, now);
            log.warn("Rapid transfer burst detected [userId={}, recentCount={}, threshold={}]",
                    userId, recentTransfers, properties.burstMaxTransfers());
            if (properties.blockOnBurst()) {
                throw new BusinessRuleException(
                        "VELOCITY_BURST_BLOCKED",
                        "Transfer Velocity Limit Exceeded",
                        "Too many transfers submitted in a short time window. Please try again later."
                );
            }
        }
    }

    private void recordAlert(
            UUID paymentId,
            UUID userId,
            String ruleCode,
            RiskSeverity severity,
            Map<String, Object> details,
            Instant now
    ) {
        String json;
        try {
            json = objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize risk alert details", ex);
        }
        requiresNewTx.executeWithoutResult(status ->
                riskAlertRepository.saveAndFlush(new RiskAlert(paymentId, userId, ruleCode, severity, json, now)));
    }
}
