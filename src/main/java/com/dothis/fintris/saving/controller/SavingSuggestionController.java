package com.dothis.fintris.saving.controller;

import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.dto.SavingSuggestionStatusRequest;
import com.dothis.fintris.saving.dto.SavingSuggestionStatusResponse;
import com.dothis.fintris.saving.service.SavingSuggestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "SavingSuggestion", description = "절약 후보 (F-02). 이번 달 1일~오늘을 지난달 같은 기간과 비교한다")
@RestController
@RequestMapping("/savings/suggestions")
@RequiredArgsConstructor
public class SavingSuggestionController {

    private final SavingSuggestionService savingSuggestionService;

    @Operation(summary = "절약 후보 목록 (05 줄일 수 있는 지출)",
            description = """
                    - INCREASED·REPEATED: 줄일 수 있는 카테고리(배달/외식·카페/간식·쇼핑/의류·문화/여가·생활/생필품) 중
                      지난달 같은 기간보다 늘어난 것. 예상 절약액은 늘어난 만큼. 반복 소비 기준에도 걸리면 REPEATED
                    - DUPLICATE: 구독료 가맹점이 2곳 이상. 가장 비싼 하나만 남기는 만큼 아낀다
                    - 야근으로 답한 거래는 계산에서 빼고 excluded로 준다
                    - 관심 없음(DISMISSED) 후보도 status로 구분해 대기(PENDING) 뒤에 준다
                    - 목표 설정한 후보, 진행 중인 절약 목표가 있는 카테고리는 빠진다""")
    @GetMapping
    public ApiResponse<SavingSuggestionListResponse> getSuggestions(@AuthenticationPrincipal Long userId) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, savingSuggestionService.getSuggestions(userId));
    }

    @Operation(summary = "절약 후보 관심 없음 (05)",
            description = "DISMISSED면 이번 달 목록 뒤쪽에 관심 없음으로 내려가고, PENDING으로 되돌릴 수 있다. 목표로 만든 후보는 409")
    @PatchMapping("/{suggestionId}")
    public ApiResponse<SavingSuggestionStatusResponse> changeStatus(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long suggestionId,
            @RequestBody @Valid SavingSuggestionStatusRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK,
                savingSuggestionService.changeStatus(userId, suggestionId, request.status()));
    }
}
