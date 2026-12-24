package com.payflow.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = {"0", "10", "10.5", "10.50", "10.1234", "1E+2", "-5.25"})
    void hasValidScaleAcceptsUpToFourDecimalPlaces(String value) {
        assertThat(MoneyUtils.hasValidScale(new BigDecimal(value))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00000", "10.12345", "10.50000", "0.000001"})
    void hasValidScaleRejectsMoreThanFourDecimalPlaces(String value) {
        assertThat(MoneyUtils.hasValidScale(new BigDecimal(value))).isFalse();
    }

    @Test
    void hasValidScaleReturnsFalseForNull() {
        assertThat(MoneyUtils.hasValidScale(null)).isFalse();
    }

    @Test
    void normalizeScalesValidAmountsToFourDecimalPlaces() {
        assertThat(MoneyUtils.normalize(new BigDecimal("100")))
                .isEqualTo(new BigDecimal("100.0000"));
        assertThat(MoneyUtils.normalize(new BigDecimal("100.5")))
                .isEqualTo(new BigDecimal("100.5000"));
        assertThat(MoneyUtils.normalize(new BigDecimal("100.1234")))
                .isEqualTo(new BigDecimal("100.1234"));
        assertThat(MoneyUtils.normalize(new BigDecimal("0")))
                .isEqualTo(new BigDecimal("0.0000"));
        assertThat(MoneyUtils.normalize(new BigDecimal("0E+1000")))
                .isEqualTo(new BigDecimal("0.0000"));
        assertThat(MoneyUtils.normalize(new BigDecimal("1E+5")))
                .isEqualTo(new BigDecimal("100000.0000"));
        assertThat(MoneyUtils.normalize(new BigDecimal("999999999999999.9999")))
                .isEqualTo(new BigDecimal("999999999999999.9999"));
        assertThat(MoneyUtils.normalize(new BigDecimal("0.0001")))
                .isEqualTo(new BigDecimal("0.0001"));
    }

    @Test
    void normalizeRejectsNull() {
        assertThatThrownBy(() -> MoneyUtils.normalize(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.12345", "0.00000", "100.50000"})
    void normalizeRejectsScaleExceedingFour(String value) {
        assertThatThrownBy(() -> MoneyUtils.normalize(new BigDecimal(value), "feeAmount"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("feeAmount")
                .hasMessageContaining("4");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1000000000000000.0000",
            "1E+20",
            "1E+1000",
            "-1000000000000000",
            "1E+2147483647",
            "-1E+2147483647"
    })
    void normalizeRejectsValuesExceedingNumeric19Scale4(String value) {
        assertThatThrownBy(() -> MoneyUtils.normalize(new BigDecimal(value)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NUMERIC(19, 4)");
    }

    @Test
    void requirePositiveAcceptsStrictlyPositiveValues() {
        assertThat(MoneyUtils.requirePositive(new BigDecimal("0.0001")))
                .isEqualTo(new BigDecimal("0.0001"));
        assertThat(MoneyUtils.requirePositive(new BigDecimal("42")))
                .isEqualTo(new BigDecimal("42.0000"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0000", "-0.0001", "-100"})
    void requirePositiveRejectsZeroAndNegativeValues(String value) {
        assertThatThrownBy(() -> MoneyUtils.requirePositive(new BigDecimal(value), "transferAmount"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("transferAmount")
                .hasMessageContaining("greater than zero");
    }

    @Test
    void requireNonNegativeAcceptsZeroAndPositiveValues() {
        assertThat(MoneyUtils.requireNonNegative(new BigDecimal("0")))
                .isEqualTo(new BigDecimal("0.0000"));
        assertThat(MoneyUtils.requireNonNegative(new BigDecimal("0.0000")))
                .isEqualTo(new BigDecimal("0.0000"));
        assertThat(MoneyUtils.requireNonNegative(new BigDecimal("42.5")))
                .isEqualTo(new BigDecimal("42.5000"));
    }

    @Test
    void requireNonNegativeRejectsNegativeValues() {
        assertThatThrownBy(() -> MoneyUtils.requireNonNegative(new BigDecimal("-0.0001")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount")
                .hasMessageContaining("negative");
    }

    @Test
    void blankFieldNameDefaultsToAmount() {
        assertThatThrownBy(() -> MoneyUtils.requirePositive(BigDecimal.ZERO, "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("amount must be greater than zero");
    }
}
