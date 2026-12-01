package com.dothis.fintris.saving.dto;

import com.dothis.fintris.saving.entity.SuggestionStatus;
import io.swagger.v3.oas.annotations.media.Schema;

public record SavingSuggestionStatusResponse(
        @Schema(example = "21") Long suggestionId,
        @Schema(example = "DISMISSED") SuggestionStatus status
) {
}
