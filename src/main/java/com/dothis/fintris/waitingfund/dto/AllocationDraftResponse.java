package com.dothis.fintris.waitingfund.dto;

import com.dothis.fintris.block.entity.BlockColor;
import com.dothis.fintris.block.entity.BlockStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

// 배분하기(06 절약분 · 06-C 추가 입금) 화면 초기값. FE AllocationDraftResponse 모양에 맞춘다
@Schema(description = "나눌 돈 배분하기 초기값")
public record AllocationDraftResponse(
        WaitingFundResponse waitingFund,
        @Schema(description = "요약 카드 아래 내역. 절약분이면 목표별 절약액, 없으면 빈 배열") List<BreakdownItem> breakdown,
        @Schema(description = "요약 카드 맨 아래 안내. 없으면 null", example = "아낀 돈은 생활비에서 꺼내서 나눠요") String note,
        @Schema(description = "넣을 수 있는 블록부터(상태가 나쁜 블록 먼저), 기본 블록, 다 채운 블록 순") List<Target> targets
) {

    @Schema(description = "요약 카드 내역 한 줄")
    public record BreakdownItem(
            @Schema(example = "배달") String label,
            @Schema(example = "52000") long amount
    ) {
    }

    @Schema(description = "돈을 넣을 수 있는 블록 한 줄")
    public record Target(
            @Schema(example = "3") Long blockId,
            @Schema(description = "줄 이름. 기본 블록은 '생활비에 그냥 두기'(절약분)·'생활비에 넣기'", example = "여행") String title,
            @Schema(description = "이름 아래 문구. 없으면 null", example = "이번 달 80,000원 부족") String caption,
            @Schema(example = "I") BlockColor color,
            @Schema(example = "CAUTION") BlockStatus status,
            @Schema(description = "물 높이 0~100", example = "40") Integer fillRate,
            boolean isDefault,
            @Schema(description = "false면 더 넣을 필요가 없는 블록(목표·납부액을 다 채움)") boolean canReceive,
            @Schema(description = "처음 채워 둘 금액", example = "80000") long suggestedAmount,
            @Schema(description = "배분 요청에 그대로 보낸다", example = "7") Long version
    ) {
    }
}
