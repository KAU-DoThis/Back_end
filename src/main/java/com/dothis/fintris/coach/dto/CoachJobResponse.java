package com.dothis.fintris.coach.dto;

import com.dothis.fintris.coach.client.CoachAiJob;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Locale;

@Schema(description = "초불이 답 진행 상태. THINKING이면 1초 뒤 다시 조회하고, DONE이면 reply를 보여준다")
public record CoachJobResponse(
        @Schema(description = "조회할 때 쓰는 id. AI 서버가 답하지 못해 바로 끝났으면 null",
                example = "e2a6d92b-2153-4486-8e1a-51603d61ae37") String jobId,
        @Schema(description = "이 메시지의 순번. 조회할 때 같이 보낸다", example = "1") Long messageSeq,
        @Schema(description = "THINKING(고민 중) / DONE(답 나옴)", example = "THINKING") Status status,
        @Schema(description = "진행 안내 문구. 없으면 null", example = "블록을 확인하고 이동 제안을 준비할게요.") String message,
        @Schema(description = "플랜 단계. 단순 대화는 null") Plan plan,
        @Schema(description = "DONE일 때 초불이 답. THINKING이면 null") CoachMessageResponse reply
) {

    public enum Status {
        THINKING,
        DONE
    }

    @Schema(description = "초불이가 일을 처리하며 거치는 단계")
    public record Plan(
            @Schema(example = "여행 자금 이동 준비") String title,
            List<Step> steps
    ) {
    }

    @Schema(description = "플랜 단계 하나")
    public record Step(
            @Schema(example = "현재 블록 확인") String title,
            @Schema(description = "PENDING / RUNNING / COMPLETED / FAILED / INTERRUPTED", example = "RUNNING") String status
    ) {
    }

    public static CoachJobResponse thinking(String jobId, Long messageSeq, String message, CoachAiJob.Plan plan) {
        return new CoachJobResponse(jobId, messageSeq, Status.THINKING, message, toPlan(plan), null);
    }

    public static CoachJobResponse done(String jobId, Long messageSeq, CoachMessageResponse reply) {
        return new CoachJobResponse(jobId, messageSeq, Status.DONE, null, null, reply);
    }

    private static Plan toPlan(CoachAiJob.Plan plan) {
        if (plan == null || plan.steps() == null) {
            return null;
        }
        return new Plan(plan.title(), plan.steps().stream()
                .map(step -> new Step(step.title(), step.status() == null ? null : step.status().toUpperCase(Locale.ROOT)))
                .toList());
    }
}
