package com.payflow.payment.service;

import com.payflow.common.util.MoneyUtils;
import com.payflow.payment.config.FeeProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Calculates platform fees for payment flows using {@link FeeProperties}.
 */
@Service
@EnableConfigurationProperties(FeeProperties.class)
public class FeePolicyService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int FEE_DISPLAY_SCALE = 2;

    private final FeeProperties feeProperties;

    public FeePolicyService(FeeProperties feeProperties) {
        this.feeProperties = Objects.requireNonNull(feeProperties, "feeProperties must not be null");
    }

    /**
     * Computes the P2P transfer fee paid by the sender, rounded half-up to 2 decimal places
     * (matching customer currency precision) and normalized to ledger {@code NUMERIC(19, 4)} scale.
     */
    public BigDecimal calculateP2pFee(BigDecimal transferAmount) {
        MoneyUtils.requirePositive(transferAmount, "transferAmount");
        BigDecimal percentFee = transferAmount
                .multiply(feeProperties.p2pPercent())
                .divide(HUNDRED, FEE_DISPLAY_SCALE, RoundingMode.HALF_UP);
        BigDecimal total = percentFee.add(feeProperties.p2pFlatFee())
                .setScale(FEE_DISPLAY_SCALE, RoundingMode.HALF_UP);
        if (feeProperties.p2pMaxFee() != null && total.compareTo(feeProperties.p2pMaxFee()) > 0) {
            total = feeProperties.p2pMaxFee().setScale(FEE_DISPLAY_SCALE, RoundingMode.HALF_UP);
        }
        return MoneyUtils.normalize(total);
    }
}
