package com.dothis.fintris.devtools;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "목표 블록 기간 바꾸기 (개발 서버 시연용). null인 값은 그대로 둔다")
public record DevGoalDatesRequest(
        @Schema(description = "시작일", example = "2026-09-01") LocalDate startDate,
        @Schema(description = "기한. 과거 날짜도 된다", example = "2026-12-01") LocalDate dueDate
) {
}
