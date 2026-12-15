package com.dothis.fintris.waitingfund.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

// 배분하기 화면 'AI 제안' 결과. 금액 칸을 채우는 값일 뿐 저장하지 않는다. 확정은 POST /waiting-funds/{id}/allocations
@Schema(description = "나눌 돈 AI 제안")
public record AllocationProposalResponse(
        @Schema(example = "12") Long waitingFundId,
        @Schema(description = "블록별 추천 금액. 여기 없는 블록은 0. 합계는 나눌 돈 이하") List<Item> allocations,
        @Schema(description = "추천 이유 한 문장", example = "고정지출 납부에 부족한 금액을 먼저 보충하는 걸 추천해요.") String text,
        @Schema(description = "AI가 만든 제안이면 true. AI가 실패해 배분 화면 추천값(suggestedAmount)으로 대신했으면 false") boolean byAi
) {

    @Schema(description = "블록 하나의 추천 금액")
    public record Item(
            @Schema(example = "3") Long blockId,
            @Schema(example = "80000") long amount
    ) {
    }
}
