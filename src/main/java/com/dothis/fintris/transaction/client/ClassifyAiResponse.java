package com.dothis.fintris.transaction.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.List;

// AI 서버 → Spring 거래 분류 결과 (docs/BE_AI서버_연동명세.md 3절). 완료된 Job의 result에 담긴다. results는 요청 순서·건수와 같다
@JsonIgnoreProperties(ignoreUnknown = true)
public record ClassifyAiResponse(List<Result> results) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(
            Long transactionId,
            String categoryCode,       // null = 못 정함 또는 카테고리 없는 거래(입금·카드대금 등)
            BigDecimal confidence,
            String status,             // CONFIRMED / NEEDS_REVIEW
            boolean excluded,
            boolean needsQuestion,
            String questionType,       // UNKNOWN_ITEM / PERSONAL_TRANSFER / LOW_CONFIDENCE / LATE_NIGHT_FOOD
            List<String> questionOptions
    ) {
    }
}
