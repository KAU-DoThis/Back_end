package com.dothis.fintris.product.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.product.code.ProductErrorCode;
import com.dothis.fintris.product.dto.ProductComparisonResponse;
import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductPurpose;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import com.dothis.fintris.product.repository.ProductRepository;
import com.dothis.fintris.product.repository.ProductViewEventRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductComparisonServiceTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Mock BlockRepository blockRepository;
    @Mock ProductRepository productRepository;
    @Mock ProductViewEventRepository productViewEventRepository;
    @Mock LinkedAccountRepository linkedAccountRepository;
    @InjectMocks ProductComparisonService service;

    private Block given(BlockType type, String name, Long target, LocalDate due, BlockRule rule) {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        Block block = Block.builder().user(user).type(type).name(name).balance(500_000L)
                .targetAmount(target).startDate(TODAY).dueDate(due).rule(rule).displayOrder(1).build();
        ReflectionTestUtils.setField(block, "id", 12L);
        when(blockRepository.findByIdAndDeletedAtIsNull(12L)).thenReturn(Optional.of(block));
        return block;
    }

    private static Product product(String code, String name, String rate) {
        Product product = Product.builder().type(ProductType.SAVINGS).sector(ProductSector.BANK)
                .finCoNo("0010927").finPrdtCd(code).institution("국민은행").name(name).termMonths(12)
                .rateType(RateType.SIMPLE).reserveType(ReserveType.FREE).baseRate(new BigDecimal(rate))
                .joinMember("제한없음").baseDate(LocalDate.of(2026, 12, 1)).build();
        ReflectionTestUtils.setField(product, "id", (long) code.hashCode());
        return product;
    }

    @Test
    @DisplayName("목표형은 기한까지 꽉 찬 개월 수와 월 확보 금액으로 고르고, 블록 이름에서 목적을 찾고, 조회 기록을 남긴다")
    void goalBlock() {
        given(BlockType.GOAL, "제주도 여행", 5_000_000L, TODAY.plusMonths(14).plusDays(3),
                new BlockRule(null, null, 300_000L, null, null, null, null));
        when(productRepository.findAllByTypeAndTermMonthsLessThanEqual(ProductType.SAVINGS, 14))
                .thenReturn(List.of(product("A", "KB 자유적금", "3.0"), product("T", "여행적금", "2.0")));
        LinkedAccount kb = LinkedAccount.builder().institutionCode("0004").connectedId("x").build();
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID)).thenReturn(List.of(kb));

        ProductComparisonResponse response = service.compare(USER_ID, 12L, "SAVINGS", null);

        assertThat(response.termCap()).isEqualTo(14);
        assertThat(response.monthlyAmount()).isEqualTo(300_000);
        assertThat(response.purpose().code()).isEqualTo(ProductPurpose.TRAVEL);
        assertThat(response.purpose().source()).isEqualTo("BLOCK_NAME");
        assertThat(response.products()).extracting(ProductComparisonResponse.Item::name).containsExactly("KB 자유적금");
        ProductComparisonResponse.Item item = response.products().getFirst();
        assertThat(item.principal()).isEqualTo(3_600_000);
        assertThat(item.maturityAmount()).isEqualTo(3_600_000 + item.interestAfterTax());
        assertThat(item.goal().expectedTotal()).isEqualTo(500_000 + item.maturityAmount());
        assertThat(item.tags()).extracting(SavingsProductSelector.Tag::code).contains("MY_BANK");
        assertThat(response.unavailableReason()).isNull();
        verify(productViewEventRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("사용자가 고른 목적이 블록 이름보다 먼저다")
    void selectedPurposeFirst() {
        given(BlockType.GOAL, "제주도 여행", 5_000_000L, TODAY.plusMonths(14), BlockRule.empty());
        when(productRepository.findAllByTypeAndTermMonthsLessThanEqual(eq(ProductType.SAVINGS), anyInt()))
                .thenReturn(List.of());

        ProductComparisonResponse response = service.compare(USER_ID, 12L, "SAVINGS", ProductPurpose.PET);

        assertThat(response.purpose().code()).isEqualTo(ProductPurpose.PET);
        assertThat(response.purpose().source()).isEqualTo("SELECTED");
        assertThat(response.unavailableReason()).isEqualTo("아직 상품 정보를 불러오지 못했어요");
    }

    @Test
    @DisplayName("목적을 모르는 사용형 블록은 상품을 찾지 않고 목적을 골라 달라고 한다")
    void spendingWithoutPurpose() {
        given(BlockType.SPENDING, "생활비", null, TODAY.plusDays(20), new BlockRule(1_500_000L, 1, null, null, null, null, null));

        ProductComparisonResponse response = service.compare(USER_ID, 12L, "SAVINGS", null);

        assertThat(response.products()).isEmpty();
        assertThat(response.purposeProducts()).isEmpty();
        assertThat(response.unavailableReason()).isEqualTo("어떤 목적으로 모으는지 고르면 맞는 적금을 보여 드려요");
        verify(productRepository, never()).findAllByTypeAndTermMonthsLessThanEqual(eq(ProductType.SAVINGS), anyInt());
    }

    @Test
    @DisplayName("목표 기한이 3개월보다 가까우면 비교할 적금이 없다고 알린다")
    void goalTooSoon() {
        given(BlockType.GOAL, "부자되기", 5_000_000L, TODAY.plusMonths(2), BlockRule.empty());

        ProductComparisonResponse response = service.compare(USER_ID, 12L, "SAVINGS", null);

        assertThat(response.purpose()).isNull();
        assertThat(response.unavailableReason()).isEqualTo("목표 기한까지 3개월이 안 남아 비교할 적금이 없어요");
    }

    @Test
    @DisplayName("고정지출형 블록이나 적금이 아닌 종류는 400")
    void unsupported() {
        given(BlockType.FIXED, "월세", null, null, BlockRule.empty());

        assertThatThrownBy(() -> service.compare(USER_ID, 12L, "SAVINGS", null))
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(ProductErrorCode.PRODUCT_BLOCK_UNSUPPORTED);
        assertThatThrownBy(() -> service.compare(USER_ID, 12L, "PARKING", null))
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(ProductErrorCode.PRODUCT_TYPE_UNSUPPORTED);
    }
}
