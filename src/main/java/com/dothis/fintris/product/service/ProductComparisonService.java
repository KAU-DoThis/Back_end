package com.dothis.fintris.product.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.code.BlockErrorCode;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockCalculator;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.product.code.ProductErrorCode;
import com.dothis.fintris.product.dto.ProductComparisonResponse;
import com.dothis.fintris.product.dto.ProductComparisonResponse.Item;
import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.ProductViewEvent;
import com.dothis.fintris.product.repository.ProductRepository;
import com.dothis.fintris.product.repository.ProductViewEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// 블록 맞춤 적금 비교 (F-24, API 명세 v4 11장 GET /blocks/{blockId}/products)
// 목표형: 기한 안에 만기가 오고 월 확보 금액을 넣을 수 있는 적금. 사용형: 목적이 있을 때만, 월 배분액으로 12개월
// 목적은 사용자가 고른 값(초불이가 대화에서 알아낸 목적 포함)을 먼저 쓰고, 없으면 블록 이름에서 찾는다
@Service
@RequiredArgsConstructor
public class ProductComparisonService {

    static final String SOURCE_NAME = "금융감독원 금융상품 한눈에";
    static final String SOURCE_URL = "https://finlife.fss.or.kr/finlife/svings/fdrmEnty/list.do?menuNo=700003";
    static final String NOTICE = "정보 제공이며 가입 권유가 아니에요. 이자는 매달 같은 금액을 넣고 기본 금리를 받는다고 본 세후 예상이에요.";
    static final int SPENDING_TERM_MONTHS = 12;

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final BlockRepository blockRepository;
    private final ProductRepository productRepository;
    private final ProductViewEventRepository productViewEventRepository;
    private final LinkedAccountRepository linkedAccountRepository;

    @Transactional
    public ProductComparisonResponse compare(Long userId, Long blockId, String type, ProductPurpose selectedPurpose) {
        if (!ProductType.SAVINGS.name().equalsIgnoreCase(type)) {
            throw GeneralException.of(ProductErrorCode.PRODUCT_TYPE_UNSUPPORTED);
        }
        Block block = blockRepository.findByIdAndDeletedAtIsNull(blockId)
                .orElseThrow(() -> GeneralException.of(BlockErrorCode.BLOCK_NOT_FOUND));
        if (!block.isOwnedBy(userId)) {
            throw GeneralException.of(BlockErrorCode.BLOCK_FORBIDDEN);
        }
        if (block.getType() == BlockType.FIXED) {
            throw GeneralException.of(ProductErrorCode.PRODUCT_BLOCK_UNSUPPORTED);
        }

        ProductPurpose purpose = selectedPurpose != null ? selectedPurpose : ProductPurpose.detect(block.getName()).orElse(null);
        ProductComparisonResponse.Purpose purposeView = purpose == null ? null
                : new ProductComparisonResponse.Purpose(purpose, purpose.getLabel(),
                        selectedPurpose != null ? "SELECTED" : "BLOCK_NAME");

        LocalDate today = LocalDate.now(KST);
        BlockRule rule = block.getRule() == null ? BlockRule.empty() : block.getRule();
        boolean goal = block.getType() == BlockType.GOAL;
        long monthly;
        int termCap;
        String unavailable = null;
        if (goal && (block.getTargetAmount() == null || block.getDueDate() == null)) {
            monthly = 0;
            termCap = 0;
            unavailable = "목표 금액과 기한이 있어야 비교할 수 있어요";
        } else if (goal) {
            monthly = rule.monthlyTarget() != null ? rule.monthlyTarget()
                    : BlockCalculator.recommendedMonthlyTarget(block.getTargetAmount(), block.getBalance(), today, block.getDueDate());
            // 지금 가입하면 만기는 개월 수만큼 뒤라서, 기한까지 꽉 찬 개월 수만 쓸 수 있다
            termCap = (int) Math.max(0, ChronoUnit.MONTHS.between(today, block.getDueDate()));
            if (block.getBalance() >= block.getTargetAmount()) {
                unavailable = "이미 목표 금액을 다 모았어요";
            } else if (termCap < SavingsProductSelector.MIN_TERM_MONTHS) {
                unavailable = "목표 기한까지 3개월이 안 남아 비교할 적금이 없어요";
            }
        } else {
            monthly = rule.monthlyAmount() == null ? 0 : rule.monthlyAmount();
            termCap = SPENDING_TERM_MONTHS;
            if (purpose == null) {
                unavailable = "어떤 목적으로 모으는지 고르면 맞는 적금을 보여 드려요";
            } else if (monthly <= 0) {
                unavailable = "월 배분액이 있어야 비교할 수 있어요";
            }
        }

        List<SavingsProductSelector.Pick> main = List.of();
        List<SavingsProductSelector.Pick> purposePicks = List.of();
        if (unavailable == null) {
            List<Product> candidates = productRepository.findAllByTypeAndTermMonthsLessThanEqual(ProductType.SAVINGS,
                    Math.min(termCap, SavingsProductSelector.MAX_TERM_MONTHS));
            SavingsProductSelector.Result result = SavingsProductSelector.select(candidates,
                    new SavingsProductSelector.Request(monthly, termCap, purpose, myFinCoNos(userId)));
            // 사용형은 목적 상품만 보여준다 (생활비를 일반 적금과 비교하는 건 의미가 없다)
            main = goal ? result.products() : List.of();
            purposePicks = result.purposeProducts();
            if (main.isEmpty() && purposePicks.isEmpty()) {
                unavailable = candidates.isEmpty() ? "아직 상품 정보를 불러오지 못했어요" : "조건에 맞는 적금이 없어요";
            }
        }

        recordViews(block, Stream.concat(main.stream(), purposePicks.stream()).toList());
        Long balance = goal ? block.getBalance() : null;
        Long target = goal ? block.getTargetAmount() : null;
        return new ProductComparisonResponse(block.getId(), block.getName(), block.getType(), purposeView, monthly, termCap,
                main.stream().map(pick -> Item.of(pick, monthly, balance, target)).toList(),
                purposePicks.stream().map(pick -> Item.of(pick, monthly, balance, target)).toList(),
                unavailable,
                new ProductComparisonResponse.Source(SOURCE_NAME, SOURCE_URL, latestBaseDate(main, purposePicks)),
                NOTICE);
    }

    private Set<String> myFinCoNos(Long userId) {
        return linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId).stream()
                .map(LinkedAccount::getInstitutionCode)
                .map(InstitutionLabel::toFssCode)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private void recordViews(Block block, List<SavingsProductSelector.Pick> picks) {
        LocalDateTime now = LocalDateTime.now(KST);
        productViewEventRepository.saveAll(picks.stream()
                .map(pick -> ProductViewEvent.builder().user(block.getUser()).block(block)
                        .productId(pick.product().getId()).viewedAt(now).build())
                .toList());
    }

    private static LocalDate latestBaseDate(List<SavingsProductSelector.Pick> main, List<SavingsProductSelector.Pick> purpose) {
        return Stream.concat(main.stream(), purpose.stream())
                .map(pick -> pick.product().getBaseDate())
                .max(Comparator.naturalOrder())
                .orElse(null);
    }
}
