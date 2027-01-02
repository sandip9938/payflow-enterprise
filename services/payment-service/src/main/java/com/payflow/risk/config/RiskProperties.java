package com.payflow.risk.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payflow.risk")
public record RiskProperties(
        Duration dailyWindow,
        int burstMaxTransfers,
        Duration burstWindow,
        boolean blockOnBurst
) {

    public RiskProperties {
        dailyWindow = dailyWindow != null && !dailyWindow.isZero() && !dailyWindow.isNegative()
                ? dailyWindow
                : Duration.ofHours(24);
        burstMaxTransfers = burstMaxTransfers > 0 ? burstMaxTransfers : 5;
        burstWindow = burstWindow != null && !burstWindow.isZero() && !burstWindow.isNegative()
                ? burstWindow
                : Duration.ofSeconds(60);
    }
}
