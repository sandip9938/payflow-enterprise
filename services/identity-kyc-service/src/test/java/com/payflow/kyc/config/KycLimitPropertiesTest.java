package com.payflow.kyc.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.kyc.config.KycLimitProperties.TierLimit;
import com.payflow.kyc.domain.KycTier;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class KycLimitPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(KycConfig.class);

    @Test
    void bindsDefaultLimitsFromApplicationYml() throws Exception {
        var propertySources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));

        contextRunner
                .withInitializer(ctx -> propertySources.forEach(ps ->
                        ctx.getEnvironment().getPropertySources().addLast(ps)))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    KycLimitProperties props = ctx.getBean(KycLimitProperties.class);
                    assertThat(props.forTier(KycTier.TIER_0).maxSingleTransaction())
                            .isEqualByComparingTo("1000.0000");
                    assertThat(props.forTier(KycTier.TIER_0).maxDailyTransfer())
                            .isEqualByComparingTo("2000.0000");
                    assertThat(props.forTier(KycTier.TIER_0).maxSingleDeposit())
                            .isEqualByComparingTo("5000.0000");
                    assertThat(props.forTier(KycTier.TIER_1).maxSingleTransaction())
                            .isEqualByComparingTo("25000.0000");
                    assertThat(props.forTier(KycTier.TIER_2).maxDailyTransfer())
                            .isEqualByComparingTo("1000000.0000");
                });
    }

    @Test
    void normalizesLimitsToScale4AndResolvesByTier() {
        TierLimit t0 = new TierLimit(new BigDecimal("1000"), new BigDecimal("2000.5"), new BigDecimal("5000.00"));
        TierLimit t1 = new TierLimit(new BigDecimal("25000"), new BigDecimal("100000"), new BigDecimal("100000"));
        TierLimit t2 = new TierLimit(new BigDecimal("200000"), new BigDecimal("1000000"), new BigDecimal("500000"));

        KycLimitProperties properties = new KycLimitProperties(t0, t1, t2);

        assertThat(properties.forTier(KycTier.TIER_0).maxSingleTransaction())
                .isEqualByComparingTo("1000.0000");
        assertThat(properties.forTier(KycTier.TIER_0).maxSingleTransaction().scale()).isEqualTo(4);
        assertThat(properties.forTier(KycTier.TIER_1)).isEqualTo(t1);
        assertThat(properties.forTier(KycTier.TIER_2)).isEqualTo(t2);
    }

    @Test
    void rejectsNonPositiveExcessScaleAndInvertedTierLimits() {
        assertThatThrownBy(() -> new TierLimit(BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("100")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TierLimit(new BigDecimal("-1"), new BigDecimal("100"), new BigDecimal("100")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TierLimit(new BigDecimal("1.12345"), new BigDecimal("100"), new BigDecimal("100")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TierLimit(new BigDecimal("500"), new BigDecimal("400"), new BigDecimal("100")))
                .isInstanceOf(IllegalArgumentException.class);

        TierLimit low = new TierLimit(new BigDecimal("1000"), new BigDecimal("2000"), new BigDecimal("5000"));
        TierLimit mid = new TierLimit(new BigDecimal("25000"), new BigDecimal("100000"), new BigDecimal("100000"));
        TierLimit inverted = new TierLimit(new BigDecimal("500"), new BigDecimal("1000"), new BigDecimal("1000"));

        assertThatThrownBy(() -> new KycLimitProperties(mid, inverted, mid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tier1.maxSingleTransaction");
        assertThatThrownBy(() -> new KycLimitProperties(low, mid, inverted))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tier2.maxSingleTransaction");
    }
}
