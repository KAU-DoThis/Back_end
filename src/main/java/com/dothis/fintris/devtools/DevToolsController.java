package com.dothis.fintris.devtools;

import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// DEV_TOOLS_ENABLED=true일 때만 생긴다. 실서비스 서버에서는 켜지 않는다
@Tag(name = "Dev", description = "개발 서버 테스트용 (DEV_TOOLS_ENABLED=true일 때만)")
@RestController
@RequestMapping("/dev")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "dev-tools.enabled", havingValue = "true")
public class DevToolsController {

    private final DevToolsService devToolsService;
    private final DevDemoService devDemoService;
    private final DevBlocksService devBlocksService;
    private final DevOnboardingResetService devOnboardingResetService;

    @Operation(summary = "테스트 계좌 잔액 설정",
            description = "로그인한 계정에 가짜 은행 계좌를 만들거나 잔액을 바꾼다. CODEF를 부르지 않는다")
    @PutMapping("/test-account")
    public ApiResponse<DevTestAccountResponse> setTestAccount(@AuthenticationPrincipal Long userId,
                                                              @Valid @RequestBody DevTestAccountRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, devToolsService.setTestAccount(userId, request.balance()));
    }

    @Operation(summary = "온보딩(블록 구성) 초기화",
            description = "같은 계정으로 04 블록 구성부터 다시 시연할 수 있게 블록·이동 기록·나눌 돈·더치페이 묶음·블록 확정 여부를 지운다. "
                    + "연동 계좌(잔액)·거래(시연 거래 포함)·동의·튜토리얼은 그대로 둔다. "
                    + "거래는 남기고 블록 반영만 푼다")
    @PostMapping("/onboarding/reset")
    public ApiResponse<DevOnboardingResetResponse> resetOnboarding(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, devOnboardingResetService.reset(userId));
    }

    @Operation(summary = "블록 확정 시각 옮기기",
            description = "확정 시각을 과거로 옮기고, 그 뒤 출금을 블록에 바로 반영한다(늦추면 되돌린다). "
                    + "시연 거래를 넣고 블록을 확정한 뒤, 예: 2026-11-01T00:00:00으로 옮기면 11월 지출이 블록에서 빠진 모습이 된다. "
                    + "앞당긴 기간의 입금은 확정 때 이미 잔액에 들어가 있어 나눌 돈으로 만들지 않고, "
                    + "마지막에 블록 합 + 나눌 돈 합이 실제 잔액과 맞게 기본 블록을 맞춘다. "
                    + "블록 확정 전이면 409 DEV_BLOCKS_NOT_CONFIRMED")
    @PutMapping("/blocks-confirmed-at")
    public ApiResponse<DevBlocksConfirmedAtResponse> moveBlocksConfirmedAt(
            @AuthenticationPrincipal Long userId, @Valid @RequestBody DevBlocksConfirmedAtRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                devBlocksService.moveBlocksConfirmedAt(userId, request.confirmedAt()));
    }

    @Operation(summary = "목표 블록 기간 바꾸기",
            description = "목표형 블록의 시작일·기한을 과거 날짜로도 바꾼다 (기한 지난 목표·달성 화면 시연용). "
                    + "보낸 값만 바꾼다. 내 목표형 블록이 아니면 404 DEV_GOAL_BLOCK_NOT_FOUND, "
                    + "시작일이 기한보다 늦으면 400 DEV_GOAL_DATES_INVALID")
    @PutMapping("/blocks/{blockId}/goal-dates")
    public ApiResponse<DevGoalDatesResponse> changeGoalDates(@AuthenticationPrincipal Long userId,
                                                             @PathVariable Long blockId,
                                                             @Valid @RequestBody DevGoalDatesRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                devBlocksService.changeGoalDates(userId, blockId, request.startDate(), request.dueDate()));
    }

    @Operation(summary = "시연 거래 3개월치 넣기",
            description = "대학생 1명의 가짜 거래 3개월치 197건(분류 결과 포함)을 테스트 계좌에 넣는다. "
                    + "매달 같은 날짜가 유지되게 개월 단위로 옮겨 가장 늦은 거래가 어제 이전 한 달 안에 오게 하고, 이미 넣은 거래도 블록에 반영 전이면 다시 옮긴다. "
                    + "블록 확정 전에 넣어야 구성안에 고정지출(월세·통신비·멜론·넷플릭스)이 잡힌다. "
                    + "블록에는 반영하지 않고, 여러 번 눌러도 중복되지 않는다")
    @PostMapping("/demo-transactions")
    public ApiResponse<DevDemoTransactionsResponse> loadDemoTransactions(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED, devDemoService.loadDemoTransactions(userId));
    }
}
