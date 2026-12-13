package com.dothis.fintris.coach.dto;

import com.dothis.fintris.coach.entity.Mood;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "초불이의 방 입장")
public record CoachRoomResponse(
        @Schema(description = "이번 대화 id. 메시지마다 같이 보낸다", example = "6f1c2e0a-3b7d-4c55-9a1e-2d8f0b9c7a41") String sessionId,
        @Schema(description = "첫 인사. 기분에 맞춰 서버가 정하고, 기분이 나쁘면 상태가 가장 나쁜 블록 이름을 넣는다", example = "생활비 블록이 조금 빠듯해요. 같이 살펴볼까요?") String greeting,
        @Schema(description = "추천 질문 3개. 누르면 그 글자를 일반 메시지로 보낸다",
                example = "[\"이번 달 생활비 얼마 남았어?\", \"어디서 돈을 아낄 수 있을까?\", \"여행 블록에서 생활비로 5만원 옮겨줘\"]")
        List<String> suggestions,
        @Schema(description = "초불이 기분. 블록 상태로 정한다 (HAPPY·NEUTRAL·WORRIED·SAD). "
                + "소진 속도 경고를 받고도 더 쓰면 점수와 관계없이 ANGRY", example = "NEUTRAL") Mood mood,
        @Schema(description = "기분 점수 0~100. 100점에서 주의 블록 −15, 위험 블록 −30 (블록이 없으면 50)", example = "70") int moodScore
) {
}
