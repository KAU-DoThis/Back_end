package com.dothis.fintris.devtools;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "목표 블록 기간 바꾸기 결과")
public record DevGoalDatesResponse(
        @Schema(example = "7") Long blockId,
        @Schema(example = "2026-09-01") LocalDate startDate,
        @Schema(example = "2026-12-01") LocalDate dueDate
) {
}
