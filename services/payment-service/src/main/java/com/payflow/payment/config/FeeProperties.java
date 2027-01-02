package com.payflow.payment.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configurable transfer fee policy bound from {@code payflow.fees.*}.
 *
 * @param p2pPercent percentage fee rate in percent units (e.g., {@code 2.00} = 2%)
 * @param p2pFlatFee fixed flat fee added to each P2P transfer
 * @param p2pMaxFee  optional maximum cap on the calculated fee ({@code null} means uncapped)
 */
@ConfigurationProperties(prefix = "payflow.fees")
public record FeeProperties(
        BigDecimal p2pPercent,
        BigDecimal p2pFlatFee,
        BigDecimal p2pMaxFee
) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public FeeProperties {
        p2pPercent = p2pPercent != null ? p2pPercent : BigDecimal.ZERO;
        p2pFlatFee = p2pFlatFee != null ? p2pFlatFee : BigDecimal.ZERO;
        if (p2pPercent.signum() < 0 || p2pPercent.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException("payflow.fees.p2p-percent must be between 0 and 100");
        }
        if (p2pFlatFee.signum() < 0) {
            throw new IllegalArgumentException("payflow.fees.p2p-flat-fee must not be negative");
        }
        if (p2pMaxFee != null && p2pMaxFee.signum() < 0) {
            throw new IllegalArgumentException("payflow.fees.p2p-max-fee must not be negative");
        }
    }
}
