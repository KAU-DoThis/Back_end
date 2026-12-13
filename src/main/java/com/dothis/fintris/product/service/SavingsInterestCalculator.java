package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.RateType;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

// 적금 만기 이자 (F-24). 매달 같은 날 같은 금액을 넣는다고 보고 원 단위로 버린다
// 단리 = 월 납입액 × 개월 수 × (개월 수 + 1) ÷ 2 × 연이율 ÷ 12 (기능명세서 F-24)
// 복리 = 납입마다 월 복리로 불린 이자의 합: Σ 월 납입액 × ((1 + 연이율 ÷ 12)^남은 개월 − 1)
public final class SavingsInterestCalculator {

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal PERCENT_TO_MONTHLY = BigDecimal.valueOf(1200);
    private static final long TAX_PER_MILLE = 154; // 이자소득세 14% + 지방소득세 1.4%

    private SavingsInterestCalculator() {
    }

    public record Interest(long beforeTax, long tax, long afterTax) {
    }

    public static Interest calculate(long monthlyAmount, int months, BigDecimal annualRatePercent, RateType rateType) {
        BigDecimal monthlyRate = annualRatePercent.divide(PERCENT_TO_MONTHLY, MC);
        BigDecimal monthly = BigDecimal.valueOf(monthlyAmount);
        BigDecimal interest;
        if (rateType == RateType.COMPOUND) {
            interest = BigDecimal.ZERO;
            BigDecimal growth = BigDecimal.ONE.add(monthlyRate);
            for (int k = 1; k <= months; k++) {
                interest = interest.add(monthly.multiply(growth.pow(k, MC).subtract(BigDecimal.ONE), MC), MC);
            }
        } else {
            long monthSum = (long) months * (months + 1) / 2;
            interest = monthly.multiply(BigDecimal.valueOf(monthSum)).multiply(monthlyRate, MC);
        }
        long beforeTax = interest.setScale(0, RoundingMode.FLOOR).longValueExact();
        long tax = beforeTax * TAX_PER_MILLE / 1000;
        return new Interest(beforeTax, tax, beforeTax - tax);
    }
}
