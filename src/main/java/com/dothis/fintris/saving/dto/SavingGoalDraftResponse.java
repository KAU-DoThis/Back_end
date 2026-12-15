package com.dothis.fintris.saving.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

// 12 절약 목표 설정 화면 초기값. 초불이 절약 목표 제안 카드(SavingGoalProposalCard)와 같은 계산이다
// 저장할 때는 POST /saving-goals에 categoryId, targetCount(없으면 사용자가 정한 targetAmount), startDate, endDate,
// suggestionId와 사용자가 고른 linkedBlockId를 보낸다
@Schema(description = "절약 목표 설정 화면 초기값")
public record SavingGoalDraftResponse(
        @Schema(example = "4") Long categoryId,
        @Schema(example = "택시") String categoryName,
        @Schema(description = "추천 목표 횟수 = 지난달 횟수 × 2/3 (내림). 지난달 결제가 2회 미만이면 null(금액을 직접 정한다)",
                example = "4")
        Integer targetCount,
        @Schema(description = "추천 목표 지출액 = 지난달 1회 평균 × 목표 횟수. 추천 횟수가 없으면 null", example = "56000")
        Long targetAmount,
        @Schema(example = "2026-12-15") LocalDate startDate,
        @Schema(example = "2027-01-14") LocalDate endDate,
        @Schema(description = "연결할 절약 후보. suggestionId로 불렀으면 그 값, 아니면 같은 카테고리의 대기 중 후보. 없으면 null",
                example = "21")
        Long suggestionId,
        @Schema(description = "지난달 지출 (기준)", example = "84000") long lastMonthAmount,
        @Schema(description = "지난달 결제 횟수 (기준)", example = "6") int lastMonthCount,
        @Schema(description = "1회 평균 금액. 지난달에 쓴 적이 없으면 null", example = "14000") Long averageAmount,
        @Schema(description = "예상 절약액 = 지난달 지출 - 추천 목표 지출액. 추천 목표가 없으면 null", example = "28000")
        Long expectedSaving
) {
}
