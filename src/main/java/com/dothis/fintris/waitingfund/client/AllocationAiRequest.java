package com.dothis.fintris.waitingfund.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;

// Spring → AI 나눌 돈 'AI 제안' (AI 레포 app/schemas/allocation.py AllocationProposalRequest)
// 맨 위 객체는 AI가 모르는 키를 받으면 422로 거절하므로 정한 키만 보낸다. 값이 없는 키는 보내지 않는다
// allocationAllowed: 서버가 판단한 배분 가능 여부(목표·납부액을 다 채운 블록은 false). AI는 false인 블록에 넣지 않는다
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AllocationAiRequest(
        Long userId,
        String requestId,
        Fund waitingFund,
        List<AiBlock> blocks
) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Fund(Long waitingFundId, long amount, String label) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AiBlock(
            Long blockId,
            String name,
            String type,
            long balance,
            Long capacity,
            Long targetAmount,
            String status,
            Boolean isDefault,
            LocalDate dueDate,
            @JsonProperty("dDay") Long dDay,
            Rule rule,
            Long shortfallAmount,
            boolean allocationAllowed
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(Long monthlyAmount, Long monthlyTarget, Long payAmount, Integer payDay) {
    }
}
