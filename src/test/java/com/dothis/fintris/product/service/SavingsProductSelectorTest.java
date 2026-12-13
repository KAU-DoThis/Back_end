package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SavingsProductSelectorTest {

    private static Product product(String code, String name, int term, String rate, String joinMember) {
        return product(code, name, term, rate, joinMember, null, false);
    }

    private static Product product(String code, String name, int term, String rate, String joinMember,
                                   Long maxLimit, boolean restricted) {
        return Product.builder().type(ProductType.SAVINGS).sector(ProductSector.BANK)
                .finCoNo("C" + code).finPrdtCd(code).institution("은행" + code).name(name).termMonths(term)
                .rateType(RateType.SIMPLE).reserveType(ReserveType.FREE)
                .baseRate(new BigDecimal(rate)).maxRate(new BigDecimal(rate))
                .joinMember(joinMember).joinRestricted(restricted).maxLimit(maxLimit)
                .baseDate(LocalDate.of(2026, 12, 1)).build();
    }

    private static SavingsProductSelector.Request request(ProductPurpose purpose) {
        return new SavingsProductSelector.Request(300_000, 14, purpose, Set.of());
    }

    private static List<String> names(List<SavingsProductSelector.Pick> picks) {
        return picks.stream().map(pick -> pick.product().getName()).toList();
    }

    @Test
    @DisplayName("기한 안·월 한도 이상·가입 제한 없는 상품만 기본 금리순으로 3개 고른다")
    void filtersAndSorts() {
        List<Product> candidates = List.of(
                product("A", "적금A", 12, "3.0", "제한없음"),
                product("B", "적금B", 24, "5.0", "제한없음"),                 // 기한(14개월)보다 길다
                product("C", "적금C", 12, "4.0", "제한없음", 200_000L, false), // 월 한도 20만 원 < 30만 원
                product("D", "적금D", 12, "4.5", "제한없음", null, true),      // 가입 제한
                product("E", "적금E", 12, "3.5", "만 17세 미만의 실명의 개인"),  // 확인할 수 없는 가입 조건
                product("F", "적금F", 6, "3.2", "개인"),
                product("G", "적금G", 12, "2.0", "누구나 가입가능"),
                product("H", "적금H", 12, "1.0", "제한없음"));

        SavingsProductSelector.Result result = SavingsProductSelector.select(candidates, request(null));

        assertThat(names(result.products())).containsExactly("적금F", "적금A", "적금G");
        assertThat(result.purposeProducts()).isEmpty();
    }

    @Test
    @DisplayName("기본 목록에는 한 금융사를 하나만 넣는다")
    void oneProductPerInstitution() {
        Product web = product("A", "e-정기적금", 12, "4.5", "제한없음");
        Product branch = Product.builder().type(ProductType.SAVINGS).sector(ProductSector.BANK)
                .finCoNo("CA").finPrdtCd("A2").institution("은행A").name("정기적금").termMonths(12)
                .rateType(RateType.SIMPLE).reserveType(ReserveType.FIXED).baseRate(new BigDecimal("4.5"))
                .joinMember("제한없음").baseDate(LocalDate.of(2026, 12, 1)).build();

        SavingsProductSelector.Result result = SavingsProductSelector.select(
                List.of(web, branch, product("B", "적금B", 12, "3.0", "제한없음")), request(null));

        assertThat(names(result.products())).containsExactly("e-정기적금", "적금B");
    }

    @Test
    @DisplayName("한 상품은 기한 안에서 가장 긴 기간 하나만 남긴다")
    void longestTermPerProduct() {
        SavingsProductSelector.Result result = SavingsProductSelector.select(List.of(
                product("A", "적금A", 6, "3.5", "제한없음"),
                product("A", "적금A", 12, "3.0", "제한없음")), request(null));

        assertThat(result.products()).hasSize(1);
        assertThat(result.products().getFirst().product().getTermMonths()).isEqualTo(12);
    }

    @Test
    @DisplayName("목적 상품은 기본 목록 순서를 바꾸지 않고 따로 보여주며, 가입 조건이 있으면 태그를 단다")
    void purposeProducts() {
        SavingsProductSelector.Result result = SavingsProductSelector.select(List.of(
                product("A", "적금A", 12, "3.0", "제한없음"),
                product("T", "여행스케치적금", 12, "2.5", "제한없음"),
                product("P", "펫 적금", 12, "2.8", "반려동물 양육중인 개인고객")), request(ProductPurpose.PET));

        assertThat(names(result.products())).containsExactly("적금A", "여행스케치적금");
        assertThat(names(result.purposeProducts())).containsExactly("펫 적금");
        assertThat(result.purposeProducts().getFirst().tags())
                .extracting(SavingsProductSelector.Tag::code).contains("PURPOSE", "CHECK_CONDITIONS");
    }

    @Test
    @DisplayName("지금 쓰는 은행이면 태그만 달고 순서는 그대로다")
    void myBankTagOnly() {
        SavingsProductSelector.Result result = SavingsProductSelector.select(List.of(
                product("A", "적금A", 12, "3.0", "제한없음"),
                product("B", "적금B", 12, "2.0", "제한없음")),
                new SavingsProductSelector.Request(300_000, 14, null, Set.of("CB")));

        assertThat(names(result.products())).containsExactly("적금A", "적금B");
        assertThat(result.products().get(1).tags()).extracting(SavingsProductSelector.Tag::code).contains("MY_BANK");
    }

    @Test
    @DisplayName("남은 기간이 3개월보다 짧거나 모을 돈이 없으면 고르지 않는다")
    void tooShort() {
        List<Product> candidates = List.of(product("A", "적금A", 3, "3.0", "제한없음"));

        assertThat(SavingsProductSelector.select(candidates,
                new SavingsProductSelector.Request(300_000, 2, null, Set.of())).products()).isEmpty();
        assertThat(SavingsProductSelector.select(candidates,
                new SavingsProductSelector.Request(0, 12, null, Set.of())).products()).isEmpty();
    }
}
