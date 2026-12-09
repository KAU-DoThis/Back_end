package com.dothis.fintris.saving.dto;

import com.dothis.fintris.saving.entity.SuggestionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record SavingSuggestionStatusRequest(
        @Schema(description = "DISMISSED(관심 없음) · PENDING(되돌리기)", example = "DISMISSED")
        @NotNull SuggestionStatus status
) {
}
