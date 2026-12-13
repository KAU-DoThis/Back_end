package com.dothis.fintris.product.service;

import com.dothis.fintris.product.client.FssProductClient;
import com.dothis.fintris.product.client.FssProductClient.BaseInfo;
import com.dothis.fintris.product.client.FssProductClient.Option;
import com.dothis.fintris.product.client.FssProductClient.SavingPage;
import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductLoaderTest {

    @Mock FssProductClient fssProductClient;
    @Mock ProductStore productStore;
    @InjectMocks ProductLoader productLoader;

    private static final BaseInfo BASE = new BaseInfo("0010001", "WR0001F", "우리은행", "우리SUPER주거래적금",
            "영업점,인터넷", "급여 이체 시 연 0.7%p", "실명의 개인", "1", null, "20261201");

    private static Option option(String rateType, String reserveType, Integer term, String rate) {
        return new Option("0010001", "WR0001F", rateType, reserveType, term, rate == null ? null : new BigDecimal(rate),
                new BigDecimal("4.1"));
    }

    @Test
    @DisplayName("공시의 상품 정보와 기간별 금리를 합쳐 한 행으로 만든다")
    void toProduct() {
        Product product = ProductLoader.toProduct(ProductSector.BANK, BASE, option("S", "F", 12, "2.70"), LocalDate.of(2026, 12, 12));

        assertThat(product.getType()).isEqualTo(ProductType.SAVINGS);
        assertThat(product.getSector()).isEqualTo(ProductSector.BANK);
        assertThat(product.isJoinRestricted()).isFalse();
        assertThat(product.getInstitution()).isEqualTo("우리은행");
        assertThat(product.getTermMonths()).isEqualTo(12);
        assertThat(product.getRateType()).isEqualTo(RateType.SIMPLE);
        assertThat(product.getReserveType()).isEqualTo(ReserveType.FREE);
        assertThat(product.getBaseRate()).isEqualByComparingTo("2.70");
        assertThat(product.getMaxRate()).isEqualByComparingTo("4.1");
        assertThat(product.getBaseDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    @DisplayName("기간·금리·유형을 모르거나 상품 정보가 없는 행은 건너뛴다")
    void skipsUnknown() {
        LocalDate today = LocalDate.of(2026, 12, 12);
        assertThat(ProductLoader.toProduct(ProductSector.BANK, BASE, option("X", "S", 12, "2.7"), today)).isNull();
        assertThat(ProductLoader.toProduct(ProductSector.BANK, BASE, option("S", "S", null, "2.7"), today)).isNull();
        assertThat(ProductLoader.toProduct(ProductSector.BANK, BASE, option("S", "S", 12, null), today)).isNull();
        assertThat(ProductLoader.toProduct(ProductSector.BANK, null, option("S", "S", 12, "2.7"), today)).isNull();
    }

    @Test
    @DisplayName("은행·저축은행의 모든 쪽을 받아 같은 상품 행은 하나만 남긴다")
    void fetchesAllPages() {
        SavingPage page = new SavingPage(2, List.of(BASE), List.of(option("S", "S", 12, "2.7"), option("M", "S", 12, "2.8")));
        when(fssProductClient.fetchSavings(anyString(), anyInt())).thenReturn(page);

        List<Product> products = productLoader.fetchSavings();

        verify(fssProductClient).fetchSavings("020000", 2);
        verify(fssProductClient).fetchSavings("030300", 2);
        assertThat(products).hasSize(2);
    }

    @Test
    @DisplayName("하나라도 받지 못하면 DB를 바꾸지 않는다")
    void keepsDbOnFailure() {
        when(fssProductClient.isConfigured()).thenReturn(true);
        when(fssProductClient.fetchSavings(anyString(), anyInt()))
                .thenThrow(new FssProductClient.FssApiException("오류 020 일일 검색 허용량 초과"));

        productLoader.loadSavings();

        verify(productStore, never()).replaceAll(any(), any());
    }

    @Test
    @DisplayName("인증키가 없으면 부르지 않는다")
    void skipsWithoutKey() {
        when(fssProductClient.isConfigured()).thenReturn(false);

        productLoader.loadSavings();

        verify(fssProductClient, never()).fetchSavings(anyString(), anyInt());
    }
}
