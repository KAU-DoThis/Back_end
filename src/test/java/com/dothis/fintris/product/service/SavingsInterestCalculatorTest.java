package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.RateType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class SavingsInterestCalculatorTest {

    @Test
    @DisplayName("단리는 명세 공식대로: 월 10만 원 × 12개월 × 연 3% → 세전 19,500원, 세금 15.4% 3,003원")
    void simple() {
        SavingsInterestCalculator.Interest interest =
                SavingsInterestCalculator.calculate(100_000, 12, new BigDecimal("3.0"), RateType.SIMPLE);

        assertThat(interest).isEqualTo(new SavingsInterestCalculator.Interest(19_500, 3_003, 16_497));
    }

    @Test
    @DisplayName("월 복리는 단리보다 조금 많다: 같은 조건에서 세전 19,679원")
    void compound() {
        SavingsInterestCalculator.Interest interest =
                SavingsInterestCalculator.calculate(100_000, 12, new BigDecimal("3.0"), RateType.COMPOUND);

        assertThat(interest.beforeTax()).isEqualTo(19_679);
        assertThat(interest.afterTax()).isEqualTo(19_679 - 19_679 * 154 / 1000);
    }

    @Test
    @DisplayName("금리가 0이면 이자도 0")
    void zeroRate() {
        assertThat(SavingsInterestCalculator.calculate(100_000, 12, BigDecimal.ZERO, RateType.SIMPLE).beforeTax())
                .isZero();
    }
}
