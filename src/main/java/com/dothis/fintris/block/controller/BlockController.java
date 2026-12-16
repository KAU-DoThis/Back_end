package com.dothis.fintris.block.controller;

import com.dothis.fintris.block.dto.BlockCategoryRequest;
import com.dothis.fintris.block.dto.BlockCreateRequest;
import com.dothis.fintris.block.dto.BlockDeleteResponse;
import com.dothis.fintris.block.dto.BlockDetailResponse;
import com.dothis.fintris.block.dto.BlockHistoryResponse;
import com.dothis.fintris.block.dto.BlockListResponse;
import com.dothis.fintris.block.dto.BlockOrderRequest;
import com.dothis.fintris.block.dto.BlockProposalConfirmRequest;
import com.dothis.fintris.block.dto.BlockProposalConfirmResponse;
import com.dothis.fintris.block.dto.BlockResetResponse;
import com.dothis.fintris.block.dto.BlockProposalPreviewRequest;
import com.dothis.fintris.block.dto.BlockProposalPreviewResponse;
import com.dothis.fintris.block.dto.BlockProposalResponse;
import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.dto.BlockUpdateRequest;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.service.BlockDetailService;
import com.dothis.fintris.block.service.BlockProposalService;
import com.dothis.fintris.block.service.BlockRedoService;
import com.dothis.fintris.block.service.BlockResetService;
import com.dothis.fintris.block.service.BlockService;
import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Block", description = "금융 블록 (F-04)")
@RestController
@RequestMapping("/blocks")
@RequiredArgsConstructor
public class BlockController {

    private final BlockService blockService;
    private final BlockProposalService blockProposalService;
    private final BlockDetailService blockDetailService;
    private final BlockResetService blockResetService;
    private final BlockRedoService blockRedoService;

    @Operation(summary = "블록 목록 조회", description = "display_order 순, 삭제된 블록 제외")
    @GetMapping
    public ApiResponse<BlockListResponse> getBlocks(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "블록 유형 필터") @RequestParam(required = false) BlockType type) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                new BlockListResponse(blockService.getBlocks(userId, type)));
    }

    @Operation(summary = "블록 상세 조회", description = "유형별 detail (사용형 02 / 목표형 02-1 / 고정지출형 02-2)")
    @GetMapping("/{blockId}")
    public ApiResponse<BlockDetailResponse> getBlock(@AuthenticationPrincipal Long userId, @PathVariable Long blockId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockDetailService.getDetail(userId, blockId));
    }

    @Operation(summary = "블록 생성",
            description = "목표형은 targetAmount·dueDate 필수, 고정지출형은 rule.payDay·payAmount 필수")
    @PostMapping
    public ApiResponse<BlockResponse> createBlock(
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid BlockCreateRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED, blockService.createBlock(userId, request));
    }

    @Operation(summary = "블록 기록", description = "배분·이동·만듦을 최근 순으로. 들어오면 +, 나가면 -. 납부 기록은 거래 반영 후")
    @GetMapping("/{blockId}/history")
    public ApiResponse<BlockHistoryResponse> getHistory(@AuthenticationPrincipal Long userId,
                                                        @PathVariable Long blockId,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockDetailService.getHistory(userId, blockId, page, size));
    }

    @Operation(summary = "초기 블록 구성안 (온보딩 3/3)",
            description = "확정 전엔 아무것도 저장하지 않는다. 최근 3달 거래에서 찾은 고정지출과 남은 돈으로 만든 생활비 블록을 제안한다. "
                    + "redo=true(마이 '블록 구성 다시 하기')면 지금 블록·나눌 돈을 지운 뒤라고 보고 연동 잔액 전체로 제안한다")
    @GetMapping("/proposals")
    public ApiResponse<BlockProposalResponse> getProposals(@AuthenticationPrincipal Long userId,
                                                           @RequestParam(defaultValue = "false") boolean redo) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockProposalService.getProposals(userId, redo));
    }

    @Operation(summary = "초기 블록 구성 미리보기 (온보딩 3/3)",
            description = "04에서 금액을 고칠 때마다 보낸다. 확정 요청과 같은 모양 + 블록마다 proposalKey. 저장하지 않는다. "
                    + "요약(연동 잔액·나눈 돈·남는 돈, 넘치면 음수)과 블록별 하루 금액(사용형), "
                    + "경고(기본 생활비가 최근 3달 평균보다 적으면)를 돌려준다. redo=true면 지금 블록·나눌 돈을 지운 뒤 기준으로 계산한다")
    @PostMapping("/proposals/preview")
    public ApiResponse<BlockProposalPreviewResponse> previewProposals(
            @AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "false") boolean redo,
            @RequestBody @Valid BlockProposalPreviewRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockProposalService.preview(userId, request, redo));
    }

    @Operation(summary = "블록 구성 다시 하기 (마이페이지)",
            description = "초기화(POST /blocks/reset)와 확정(POST /blocks/proposals/confirm)을 한 번에 한다. 요청·응답은 확정과 같다. "
                    + "확정이 실패하면(BLOCK_INSUFFICIENT_FUNDS 등) 초기화도 되돌려 지금 블록이 그대로 남는다")
    @PostMapping("/redo")
    public ApiResponse<BlockProposalConfirmResponse> redo(
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid BlockProposalConfirmRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED, blockRedoService.redo(userId, request));
    }

    @Operation(summary = "초기 블록 확정 (온보딩 3/3)",
            description = "고친 구성안을 잔액과 함께 한 번에 만든다. 보낸 순서가 표시 순서. "
                    + "블록 합계가 연동 잔액보다 크면 BLOCK_INSUFFICIENT_FUNDS, 남는 돈은 '남은 돈' 나눌 돈")
    @PostMapping("/proposals/confirm")
    public ApiResponse<BlockProposalConfirmResponse> confirmProposals(
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid BlockProposalConfirmRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED, blockProposalService.confirm(userId, request));
    }

    @Operation(summary = "블록 구성 초기화 (마이페이지)",
            description = "블록을 처음부터 다시 짜도록 블록 구성(온보딩 04) 전으로 되돌린다. 블록·이동 기록·나눌 돈·더치페이 묶음·"
                    + "블록·나눌 돈 알림·블록 확정 여부를 지운다. 연동 계좌(잔액)·거래·동의·튜토리얼·절약 목표는 그대로 둔다. "
                    + "블록에 있던 돈은 옮기지 않는다: 다시 확정할 때 실제 잔액 전체를 새 블록과 '남은 돈'으로 나눈다. "
                    + "앱은 성공하면 온보딩 블록 구성(GET /blocks/proposals)으로 보낸다")
    @PostMapping("/reset")
    public ApiResponse<BlockResetResponse> reset(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockResetService.reset(userId));
    }

    // /order가 /{blockId}보다 먼저 매칭된다 (고정 경로 우선)
    @Operation(summary = "블록 순서 변경", description = "삭제되지 않은 내 블록 전체 ID를 원하는 순서로 보낸다")
    @PatchMapping("/order")
    public ApiResponse<BlockListResponse> changeOrder(
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid BlockOrderRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                new BlockListResponse(blockService.changeOrder(userId, request)));
    }

    @Operation(summary = "블록 수정", description = "보낸 필드만 바뀐다. 유형은 바꿀 수 없다")
    @PatchMapping("/{blockId}")
    public ApiResponse<BlockResponse> updateBlock(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long blockId,
            @RequestBody @Valid BlockUpdateRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockService.updateBlock(userId, blockId, request));
    }

    @Operation(summary = "블록 삭제", description = "소프트 삭제. 남은 잔액은 '남은 돈' 나눌 돈으로 돌아간다. 기본 블록은 삭제 불가")
    @DeleteMapping("/{blockId}")
    public ApiResponse<BlockDeleteResponse> deleteBlock(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long blockId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockService.deleteBlock(userId, blockId));
    }

    @Operation(summary = "블록 카테고리 연결 설정", description = "보낸 목록으로 통째로 바꾼다")
    @PutMapping("/{blockId}/categories")
    public ApiResponse<BlockResponse> setCategories(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long blockId,
            @RequestBody @Valid BlockCategoryRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, blockService.setCategories(userId, blockId, request));
    }
}
