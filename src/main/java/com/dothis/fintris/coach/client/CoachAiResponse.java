package com.dothis.fintris.coach.client;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

// AI 서버 → Spring. 블록 이동을 시킨 말이면 transfer에 값을 담는다. 숫자 계산은 Spring이 한다
// question은 AI가 되물을 때(waiting_for_user) 클라이언트가 채운다. AI result 본문에서는 읽지 않는다
@JsonIgnoreProperties(ignoreUnknown = true)
public record CoachAiResponse(String text, Transfer transfer, @JsonIgnore Question question) {

    public CoachAiResponse(String text, Transfer transfer) {
        this(text, transfer, null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transfer(Long fromBlockId, Long toBlockId, Long amount) {
    }

    // 되묻는 질문의 선택지. 선택지가 없으면 빈 목록
    public record Question(List<String> choices, boolean allowFreeText) {
    }
}
