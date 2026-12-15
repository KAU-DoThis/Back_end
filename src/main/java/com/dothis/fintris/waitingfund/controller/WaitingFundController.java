package com.dothis.fintris.waitingfund.controller;

import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import com.dothis.fintris.waitingfund.dto.AllocationDraftResponse;
import com.dothis.fintris.waitingfund.dto.AllocationProposalResponse;
import com.dothis.fintris.waitingfund.dto.AllocationRequest;
import com.dothis.fintris.waitingfund.dto.AllocationResponse;
import com.dothis.fintris.waitingfund.dto.WaitingFundListResponse;
import com.dothis.fintris.waitingfund.service.AllocationDraftService;
import com.dothis.fintris.waitingfund.service.AllocationProposalService;
import com.dothis.fintris.waitingfund.service.WaitingFundAllocationService;
import com.dothis.fintris.waitingfund.service.WaitingFundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "WaitingFund", description = "나눌 돈(대기 자금) (API 명세 v4 6-1장)")
@RestController
@RequestMapping("/waiting-funds")
@RequiredArgsConstructor
public class WaitingFundController {

    private final WaitingFundService waitingFundService;
    private final WaitingFundAllocationService waitingFundAllocationService;
    private final AllocationDraftService allocationDraftService;
    private final AllocationProposalService allocationProposalService;

    @Operation(summary = "나눌 돈 목록", description = "남은 금액이 있는 것만, 생긴 순서. 합계(total)를 같이 준다")
    @GetMapping
    public ApiResponse<WaitingFundListResponse> getWaitingFunds(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                WaitingFundListResponse.of(waitingFundService.getWaitingFunds(userId)));
    }

    @Operation(summary = "나눌 돈 배분하기 초기값",
            description = "배분하기 화면(06 절약분 · 06-C 추가 입금)을 열 때 부른다. 요약 카드 내역(절약분이면 목표별 절약액)과 안내 문구, "
                    + "넣을 수 있는 블록 목록과 처음 채워 둘 금액(suggestedAmount)을 준다. 상태가 나쁜 블록에 모자란 만큼 먼저 넣고, "
                    + "남는 돈은 첫 목표형 블록에 넣는다. 기본 블록에는 미리 넣지 않는다. 저장하는 것은 없다. "
                    + "다 나눈 나눌 돈이면 WAITING_FUND_NOT_FOUND")
    @GetMapping("/{waitingFundId}/allocation-draft")
    public ApiResponse<AllocationDraftResponse> getAllocationDraft(@AuthenticationPrincipal Long userId,
                                                                   @PathVariable Long waitingFundId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, allocationDraftService.getDraft(userId, waitingFundId));
    }

    @Operation(summary = "나눌 돈 AI 제안",
            description = "배분하기 화면의 'AI 제안' 버튼. AI가 블록 상태·부족액·기한을 보고 블록별 금액과 이유 한 문장을 정한다(최대 약 20초). "
                    + "서버가 다시 검증해 넣을 수 없는 블록·나눌 돈보다 큰 합계면 쓰지 않는다. AI가 실패하거나 늦으면 "
                    + "allocation-draft의 suggestedAmount와 같은 값으로 대신하고 byAi=false. 저장하는 것은 없고 확정은 /allocations로 한다. "
                    + "다 나눈 나눌 돈이면 WAITING_FUND_NOT_FOUND")
    @PostMapping("/{waitingFundId}/allocation-proposal")
    public ApiResponse<AllocationProposalResponse> proposeAllocation(@AuthenticationPrincipal Long userId,
                                                                     @PathVariable Long waitingFundId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, allocationProposalService.propose(userId, waitingFundId));
    }

    @Operation(summary = "나눌 돈 배분",
            description = "미리보기(/blocks/simulate)와 같은 계산을 거친 뒤 반영한다. leftoverTo=DEFAULT_BLOCK이면 남은 돈을 생활비에 넣는다. "
                    + "나눌 돈보다 크면 WAITING_FUND_INSUFFICIENT, 블록 version이 바뀌었으면 409")
    @PostMapping("/{waitingFundId}/allocations")
    public ApiResponse<AllocationResponse> allocate(@AuthenticationPrincipal Long userId,
                                                    @PathVariable Long waitingFundId,
                                                    @RequestBody @Valid AllocationRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED,
                waitingFundAllocationService.allocate(userId, waitingFundId, request));
    }
}
