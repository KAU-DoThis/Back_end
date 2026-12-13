package com.dothis.fintris.product.controller;

import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import com.dothis.fintris.product.dto.ProductComparisonResponse;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.service.ProductComparisonService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Product", description = "블록 맞춤 금융상품 비교 (F-24). 정보 제공이며 가입 권유·가입 연결은 하지 않는다")
@RestController
@RequestMapping("/blocks")
@RequiredArgsConstructor
public class ProductController {

    private final ProductComparisonService productComparisonService;

    @Operation(summary = "블록 맞춤 적금 비교",
            description = "목표형: 기한 안에 만기가 오고 월 확보 금액을 넣을 수 있는 적금을 기본 금리순으로 3개(금융사당 하나), "
                    + "목적이 있으면 목적 적금을 따로 2개까지. 사용형: 목적이 있을 때만 목적 적금. 고정지출형은 400")
    @GetMapping("/{blockId}/products")
    public ApiResponse<ProductComparisonResponse> compare(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long blockId,
            @Parameter(description = "상품 종류. 지금은 SAVINGS(적금)만") @RequestParam(defaultValue = "SAVINGS") String type,
            @Parameter(description = "사용자가 고른 목적(목적 칩, 초불이). 없으면 블록 이름에서 찾는다")
            @RequestParam(required = false) ProductPurpose purpose) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, productComparisonService.compare(userId, blockId, type, purpose));
    }
}
