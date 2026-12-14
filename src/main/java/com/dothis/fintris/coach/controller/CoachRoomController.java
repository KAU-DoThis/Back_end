package com.dothis.fintris.coach.controller;

import com.dothis.fintris.coach.dto.CoachJobResponse;
import com.dothis.fintris.coach.dto.CoachMessageRequest;
import com.dothis.fintris.coach.dto.CoachMessageResponse;
import com.dothis.fintris.coach.dto.CoachRoomResponse;
import com.dothis.fintris.coach.service.CoachChatService;
import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "CoachRoom", description = "초불이의 방 (F-16)")
@RestController
@RequestMapping("/coach/room")
@RequiredArgsConstructor
public class CoachRoomController {

    private final CoachChatService coachChatService;

    @Operation(summary = "방 입장",
            description = "이번 대화 id와 초불이 기분에 맞춘 첫 인사(가장 빠듯한 블록·경고를 무시한 블록 이름을 넣는다), 초불이 기분을 준다. 방에 다시 들어오면 새 대화로 시작한다")
    @GetMapping
    public ApiResponse<CoachRoomResponse> enter(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, coachChatService.enter(userId));
    }

    @Operation(summary = "초불이에게 말 걸기",
            description = "블록·나눌 돈 정보를 붙여 AI 서버에 보낸다. 블록 이동을 시킨 말이면 이동 제안 카드(아직 옮기지 않음)를 같이 준다. "
                    + "AI 서버가 답하지 못하면 aiAvailable=false와 고정 문장")
    @PostMapping("/messages")
    public ApiResponse<CoachMessageResponse> send(@AuthenticationPrincipal Long userId,
                                                  @RequestBody @Valid CoachMessageRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, coachChatService.send(userId, request));
    }

    @Operation(summary = "초불이에게 말 걸기 (진행 상태 조회형)",
            description = "기다리지 않고 바로 jobId를 준다. 앱은 GET /coach/room/jobs/{jobId}를 1초마다 불러 "
                    + "고민 중 안내 문구·플랜 단계를 보여주고, DONE이면 reply(위 API의 답과 같은 모양)를 띄운다. "
                    + "AI 서버가 접수하지 못하면 바로 DONE과 고정 문장")
    @PostMapping("/jobs")
    public ApiResponse<CoachJobResponse> submit(@AuthenticationPrincipal Long userId,
                                                @RequestBody @Valid CoachMessageRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, coachChatService.submit(userId, request));
    }

    @Operation(summary = "초불이 답 진행 상태 조회",
            description = "THINKING이면 message·plan을 보여주고 다시 조회한다. DONE이면 reply를 보여주고 조회를 멈춘다. "
                    + "끝난 답은 1시간 동안 같은 값을 준다")
    @GetMapping("/jobs/{jobId}")
    public ApiResponse<CoachJobResponse> check(@AuthenticationPrincipal Long userId,
                                               @PathVariable @Pattern(regexp = "[A-Za-z0-9-]{1,64}") String jobId,
                                               @RequestParam @NotBlank String sessionId,
                                               @RequestParam(required = false) Long messageSeq) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, coachChatService.check(userId, sessionId, jobId, messageSeq));
    }
}
