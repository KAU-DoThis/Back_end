package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

// 블록에 맞는 적금 고르기 (F-24). 목적과 상관없이 모두에게 같은 기준으로 거르고 기본 금리순으로 보여준다
// 1. 저축 기간이 3개월 이상·목표 기한 안이고, 월 한도가 모을 돈 이상이고, 공시상 가입 제한이 없는 것만
// 2. 한 상품은 기간이 가장 긴 것 하나 (같으면 이자가 많은 쪽)
// 3. 기본 목록: 누구나 가입할 수 있는 상품을 기본 금리순으로 3개. 한 금융사는 하나만 (인터넷용·창구용처럼 사실상 같은 상품이 많다)
// 4. 목적 칸: 목적이 있으면 그 목적 상품을 기본 목록과 겹치지 않게 2개까지 (가입 조건이 있으면 태그로 알린다)
// 우대 금리는 조건을 채울 수 있는지 몰라 정렬·이자 계산에 쓰지 않는다. 특정 금융사를 위로 올리지 않는다
public final class SavingsProductSelector {

    static final int MIN_TERM_MONTHS = 3;
    static final int MAX_TERM_MONTHS = 36;
    static final int MAIN_SIZE = 3;
    static final int PURPOSE_SIZE = 2;

    // 가입 대상 문구에 이런 말이 있으면 우리가 확인할 수 없는 조건이 있다고 본다 (나이 상한, 보유 계좌, 지점 방문 등)
    static final List<String> CONDITION_WORDS = List.of(
            "미만", "이하", "세~", "~만", "보유", "지점", "방문", "생일", "수급", "차상위", "배려", "장애", "부모",
            "다자녀", "반려", "어린이", "미성년", "아동", "자녀", "최초", "첫거래", "근무", "재직", "소재지", "친환경");

    private static final Comparator<Pick> BY_BASE_RATE = Comparator
            .comparing((Pick pick) -> pick.product().getBaseRate()).reversed()
            .thenComparing(Comparator.comparingLong((Pick pick) -> pick.interest().afterTax()).reversed())
            .thenComparing(pick -> pick.product().getName());

    private SavingsProductSelector() {
    }

    // termCap: 만기가 이 개월 수를 넘으면 안 된다 (목표형은 기한까지 남은 개월). myFinCoNos: 연동한 금융사(금융감독원 코드)
    public record Request(long monthlyAmount, int termCap, ProductPurpose purpose, Set<String> myFinCoNos) {
    }

    public record Tag(String code, String label) {
    }

    public record Pick(Product product, SavingsInterestCalculator.Interest interest, List<Tag> tags) {
    }

    public record Result(List<Pick> products, List<Pick> purposeProducts) {
    }

    public static Result select(List<Product> candidates, Request request) {
        int cap = Math.min(request.termCap(), MAX_TERM_MONTHS);
        if (request.monthlyAmount() <= 0 || cap < MIN_TERM_MONTHS) {
            return new Result(List.of(), List.of());
        }

        Map<String, Pick> bestByProduct = new LinkedHashMap<>();
        for (Product product : candidates) {
            if (!fits(product, request.monthlyAmount(), cap)) {
                continue;
            }
            Pick pick = new Pick(product, SavingsInterestCalculator.calculate(request.monthlyAmount(),
                    product.getTermMonths(), product.getBaseRate(), product.getRateType()), List.of());
            bestByProduct.merge(product.getFinCoNo() + "|" + product.getFinPrdtCd(), pick, SavingsProductSelector::better);
        }

        List<Pick> main = bestByProduct.values().stream()
                .filter(pick -> openToAll(pick.product().getJoinMember()))
                .sorted(BY_BASE_RATE)
                .filter(distinctBy(pick -> pick.product().getFinCoNo()))
                .limit(MAIN_SIZE)
                .map(pick -> withTags(pick, request))
                .toList();

        List<Pick> purpose = List.of();
        if (request.purpose() != null) {
            Set<Product> shown = Set.copyOf(main.stream().map(Pick::product).toList());
            purpose = bestByProduct.values().stream()
                    .filter(pick -> !shown.contains(pick.product()))
                    .filter(pick -> ProductPurpose.detect(pick.product().getName()).orElse(null) == request.purpose())
                    .sorted(BY_BASE_RATE)
                    .limit(PURPOSE_SIZE)
                    .map(pick -> withTags(pick, request))
                    .toList();
        }
        return new Result(main, purpose);
    }

    private static <T> Predicate<T> distinctBy(Function<T, String> key) {
        Set<String> seen = new HashSet<>();
        return item -> seen.add(key.apply(item));
    }

    static boolean fits(Product product, long monthlyAmount, int cap) {
        return !product.isJoinRestricted()
                && product.getTermMonths() >= MIN_TERM_MONTHS && product.getTermMonths() <= cap
                && (product.getMaxLimit() == null || product.getMaxLimit() >= monthlyAmount);
    }

    static boolean openToAll(String joinMember) {
        if (joinMember == null || joinMember.isBlank()) {
            return true;
        }
        String text = joinMember.replace(" ", "");
        if (text.contains("법인") && !text.contains("개인")) {
            return false;
        }
        return CONDITION_WORDS.stream().noneMatch(text::contains);
    }

    private static Pick better(Pick a, Pick b) {
        if (a.product().getTermMonths() != b.product().getTermMonths()) {
            return a.product().getTermMonths() > b.product().getTermMonths() ? a : b;
        }
        return a.interest().afterTax() >= b.interest().afterTax() ? a : b;
    }

    private static Pick withTags(Pick pick, Request request) {
        Product product = pick.product();
        List<Tag> tags = new ArrayList<>();
        ProductPurpose purpose = ProductPurpose.detect(product.getName()).orElse(null);
        if (purpose != null && purpose == request.purpose()) {
            tags.add(new Tag("PURPOSE", purpose.getLabel() + " 목적"));
        }
        if (request.myFinCoNos().contains(product.getFinCoNo())) {
            tags.add(new Tag("MY_BANK", "지금 쓰는 은행"));
        }
        tags.add(product.getReserveType() == ReserveType.FREE
                ? new Tag("FREE_RESERVE", "자유적립") : new Tag("FIXED_RESERVE", "정액적립"));
        if (product.getRateType() == RateType.COMPOUND) {
            tags.add(new Tag("COMPOUND", "복리"));
        }
        if (product.getMaxRate() != null && product.getMaxRate().compareTo(product.getBaseRate()) > 0) {
            tags.add(new Tag("PREFERENTIAL", "우대 금리 있음"));
        }
        if (!openToAll(product.getJoinMember())) {
            tags.add(purpose == ProductPurpose.CHILD
                    ? new Tag("CHILD_ACCOUNT", "자녀 이름으로 가입") : new Tag("CHECK_CONDITIONS", "가입 조건 확인"));
        }
        return new Pick(product, pick.interest(), List.copyOf(tags));
    }
}
