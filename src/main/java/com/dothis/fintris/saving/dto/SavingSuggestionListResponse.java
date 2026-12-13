package com.dothis.fintris.saving.dto;

import com.dothis.fintris.saving.entity.SavingSuggestion;
import com.dothis.fintris.saving.entity.SuggestionReason;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Candidate;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Excluded;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record SavingSuggestionListResponse(List<Item> suggestions, List<ExcludedItem> excluded) {

    public record Item(
            @Schema(example = "21") Long suggestionId,
            CategoryItem category,
            @Schema(description = "INCREASED · REPEATED · DUPLICATE", example = "INCREASED") SuggestionReason reason,
            @Schema(example = "지난달 같은 기간보다 +25%") String reasonLabel,
            @Schema(example = "6회 → 4회로 줄이기") String action,
            @Schema(description = "이번 달 1일~오늘 쓴 돈", example = "84000") long baseAmount,
            @Schema(description = "DUPLICATE는 null", example = "이번 달 6회") String baseCount,
            @Schema(example = "28000") long expectedSaving,
            @Schema(example = "PENDING") SuggestionStatus status
    ) {
        public static Item of(SavingSuggestion suggestion, Candidate candidate) {
            return new Item(suggestion.getId(),
                    new CategoryItem(candidate.category().getId(), candidate.category().getCode(),
                            candidate.category().getName()),
                    candidate.reason(), candidate.reasonLabel(), candidate.action(), candidate.baseAmount(),
                    candidate.baseCount(), candidate.expectedSaving(), suggestion.getStatus());
        }
    }

    public record CategoryItem(
            @Schema(example = "2") Long categoryId,
            @Schema(example = "DELIVERY_DINING") String code,
            @Schema(example = "배달/외식") String name
    ) {
    }

    public record ExcludedItem(
            @Schema(example = "배달/외식 2건") String label,
            @Schema(example = "46000") long amount,
            @Schema(example = "야근·업무로 답해서 줄일 수 없는 지출로 봤어요") String reason,
            List<Long> transactionIds
    ) {
        public static ExcludedItem from(Excluded excluded) {
            return new ExcludedItem(excluded.label(), excluded.amount(), excluded.reason(), excluded.transactionIds());
        }
    }
}
