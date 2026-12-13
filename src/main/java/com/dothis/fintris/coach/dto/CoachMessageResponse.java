package com.dothis.fintris.coach.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "초불이 답")
public record CoachMessageResponse(
        @Schema(description = "초불이 말풍선 문장. 되묻는 질문이면 질문만 담는다", example = "한 달 목표 지출액은 얼마로 할까요?") String text,
        @Schema(description = "이동을 시켰으면 TransferProposalCard, 절약 목표를 제안했으면 SavingGoalProposalCard, 아니면 null. type으로 구분한다") Object card,
        @Schema(description = "AI 서버가 답하지 못해 고정 문장으로 답했으면 false", example = "true") boolean aiAvailable,
        @Schema(description = "초불이가 되물을 때 고를 수 있는 답. 누르면 그 글자를 일반 메시지로 보낸다. 없으면 빈 배열",
                example = "[\"5만원\", \"6만원\"]") List<String> choices,
        @Schema(description = "직접 입력해서 답해도 되는지. false면 choices 중에서만 고른다", example = "true") boolean allowFreeText
) {

    // 되묻는 질문이 아닌 일반 답
    public CoachMessageResponse(String text, Object card, boolean aiAvailable) {
        this(text, card, aiAvailable, List.of(), true);
    }
}
