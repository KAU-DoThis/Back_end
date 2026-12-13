package com.dothis.fintris.product.dto;

import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import com.dothis.fintris.product.service.InstitutionLabel;
import com.dothis.fintris.product.service.SavingsProductSelector;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "블록 맞춤 적금 비교 (F-24). 정보 제공이며 가입 권유가 아니다")
public record ProductComparisonResponse(
        @Schema(example = "12") Long blockId,
        @Schema(example = "제주도 여행") String blockName,
        @Schema(example = "GOAL") BlockType blockType,
        @Schema(description = "비교에 쓴 목적. 없으면 null") Purpose purpose,
        @Schema(description = "매달 넣는다고 본 금액. 목표형은 월 확보 금액, 사용형은 월 배분액", example = "300000") long monthlyAmount,
        @Schema(description = "만기가 넘으면 안 되는 개월 수. 목표형은 기한까지, 사용형은 12", example = "14") int termCap,
        @Schema(description = "조건에 맞는 적금. 기본 금리순, 금융사당 하나, 최대 3개") List<Item> products,
        @Schema(description = "목적에 맞는 적금. 목적이 있을 때만, 최대 2개") List<Item> purposeProducts,
        @Schema(description = "보여줄 상품이 없는 이유. 있으면 목록은 비어 있다", example = "null") String unavailableReason,
        Source source,
        @Schema(example = "정보 제공이며 가입 권유가 아니에요. 이자는 매달 같은 금액을 넣고 기본 금리를 받는다고 본 세후 예상이에요.")
        String notice
) {

    public record Purpose(
            @Schema(example = "TRAVEL") ProductPurpose code,
            @Schema(example = "여행") String label,
            @Schema(description = "SELECTED(사용자·초불이가 고름) · BLOCK_NAME(블록 이름에서 찾음)", example = "BLOCK_NAME")
            String source
    ) {
    }

    public record Source(
            @Schema(example = "금융감독원 금융상품 한눈에") String name,
            @Schema(description = "공시 원문(적금 비교) 주소") String url,
            @Schema(description = "금리 기준일. 보여준 상품 중 가장 최근 공시일", example = "2026-12-01") LocalDate baseDate
    ) {
    }

    public record Item(
            @Schema(example = "301") Long productId,
            @Schema(example = "카카오뱅크") String institution,
            @Schema(description = "금융감독원 금융사 코드", example = "0015130") String institutionCode,
            @Schema(description = "배지 글자(이름 앞 두 글자)", example = "카카") String badgeText,
            @Schema(description = "배지 색. 같은 금융사는 늘 같은 색", example = "#3B82F6") String badgeColor,
            @Schema(example = "BANK") ProductSector sector,
            @Schema(example = "은행") String sectorLabel,
            @Schema(example = "카카오뱅크 자유적금") String name,
            @Schema(example = "12") int termMonths,
            @Schema(example = "SIMPLE") RateType rateType,
            @Schema(example = "FREE") ReserveType reserveType,
            @Schema(description = "기본 금리(연 %, 세전)", example = "3.0") BigDecimal baseRate,
            @Schema(description = "우대 조건을 모두 채웠을 때 최고 금리(연 %, 세전)", example = "4.1") BigDecimal maxRate,
            @Schema(description = "넣는 돈 합계 = 월 금액 × 개월", example = "3600000") long principal,
            @Schema(example = "58500") long interestBeforeTax,
            @Schema(description = "이자소득세 15.4%를 뗀 이자", example = "49491") long interestAfterTax,
            @Schema(description = "만기에 받는 돈 = 넣는 돈 + 세후 이자", example = "3649491") long maturityAmount,
            @Schema(description = "목표형만. 만기 때 블록 잔액과 합친 예상 금액과 목표 달성 여부") Goal goal,
            @Schema(example = "영업점,인터넷,스마트폰") String joinWay,
            @Schema(example = "제한없음") String joinMember,
            @Schema(description = "우대 조건 원문") String conditions,
            List<SavingsProductSelector.Tag> tags
    ) {

        public static Item of(SavingsProductSelector.Pick pick, long monthlyAmount, Long balance, Long targetAmount) {
            Product product = pick.product();
            long principal = monthlyAmount * product.getTermMonths();
            long maturity = principal + pick.interest().afterTax();
            Goal goal = targetAmount == null ? null
                    : new Goal(balance + maturity, balance + maturity >= targetAmount);
            return new Item(product.getId(), InstitutionLabel.displayName(product.getInstitution()),
                    product.getFinCoNo(), InstitutionLabel.badgeText(product.getInstitution()),
                    InstitutionLabel.badgeColor(product.getFinCoNo()), product.getSector(),
                    product.getSector().getLabel(), product.getName(), product.getTermMonths(),
                    product.getRateType(), product.getReserveType(), product.getBaseRate(), product.getMaxRate(),
                    principal, pick.interest().beforeTax(), pick.interest().afterTax(), maturity, goal,
                    product.getJoinWay(), product.getJoinMember(), product.getConditions(), pick.tags());
        }
    }

    public record Goal(
            @Schema(description = "만기 때 예상 금액 = 지금 블록 잔액 + 만기에 받는 돈", example = "4149491") long expectedTotal,
            @Schema(description = "만기 때 목표 금액을 채우는지", example = "true") boolean reachesTarget
    ) {
    }
}
