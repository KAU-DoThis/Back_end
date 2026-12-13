package com.dothis.fintris.coach.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

// AI 서버의 비동기 Job 형식. 채팅 POST는 202 접수증(Accepted)을 주고, 결과는 statusUrl을 조회한 Snapshot의 result에 담긴다
public final class CoachAiJob {

    static final String COMPLETED = "completed";
    static final String FAILED = "failed";
    static final String CANCELLED = "cancelled";
    static final String WAITING_FOR_USER = "waiting_for_user";

    private CoachAiJob() {
    }

    // messageSeq: 이 채팅 입력의 순번. 진행 중인 Job에 이어 붙으면(appended) 같은 jobId에 새 순번이 온다
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Accepted(String jobId, String status, String statusUrl, Integer pollAfterSeconds,
                           Long messageSeq, Boolean appended) {
    }

    // appliedInputSeq: AI가 모델에 반영한 마지막 입력 순번
    @JsonIgnoreProperties(ignoreUnknown = true)
    // message·plan: 진행 중 안내 문구와 플랜 단계. 단순 대화는 둘 다 null
    public record Snapshot(String jobId, String status, String message, Plan plan, CoachAiResponse result,
                           Interaction interaction, Error error, Long appliedInputSeq) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Plan(String title, List<Step> steps) {
    }

    // status: pending·running·completed·failed·interrupted
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Step(String title, String status) {
    }

    // 초불이가 되묻는 질문. 다음 일반 채팅을 보내면 AI가 질문을 닫고 그 입력으로 다시 계획한다
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Interaction(String type, String questionId, String question, List<String> options,
                              Boolean allowFreeText) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Error(String code, Boolean retryable) {
    }
}
