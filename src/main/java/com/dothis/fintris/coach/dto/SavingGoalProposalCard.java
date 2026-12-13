package com.dothis.fintris.coach.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

// "교통을 4번으로 줄여 볼까요?" 카드. 숫자는 서버가 지난달 기준으로 다시 계산한다 (AI는 카테고리만 정한다)
// 승인하면 FE가 POST /saving-goals에 categoryId, targetCount(없으면 targetAmount), startDate, endDate, suggestionId와
// 사용자가 고른 linkedBlockId를 보낸다
@Schema(description = "절약 목표 제안 카드")
public record SavingGoalProposalCard(
        @Schema(example = "SAVING_GOAL_PROPOSAL") String type,
        @Schema(example = "4") Long categoryId,
        @Schema(example = "택시") String categoryName,
        @Schema(description = "목표 횟수. 금액 목표면 null. 있으면 승인 때 targetAmount 대신 이 값을 보낸다", example = "4")
        Integer targetCount,
        @Schema(description = "목표 지출액. 횟수 목표면 지난달 1회 평균으로 계산한 값(화면 표시용)", example = "56000")
        long targetAmount,
        @Schema(example = "2026-12-13") LocalDate startDate,
        @Schema(example = "2027-01-12") LocalDate endDate,
        @Schema(description = "같은 카테고리의 대기 중인 절약 후보. 없으면 null", example = "21") Long suggestionId,
        @Schema(description = "지난달 지출 (기준)", example = "84000") long lastMonthAmount,
        @Schema(description = "지난달 결제 횟수 (기준)", example = "6") int lastMonthCount,
        @Schema(description = "1회 평균 금액. 지난달에 쓴 적이 없으면 null", example = "14000") Long averageAmount,
        @Schema(description = "예상 절약액 = 지난달 지출 - 목표 지출액", example = "28000") long expectedSaving
) {
    public static final String TYPE = "SAVING_GOAL_PROPOSAL";
}
