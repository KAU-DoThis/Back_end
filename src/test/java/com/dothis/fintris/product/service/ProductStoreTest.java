package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.Product;
import com.dothis.fintris.product.entity.ProductSector;
import com.dothis.fintris.product.entity.ProductType;
import com.dothis.fintris.product.entity.RateType;
import com.dothis.fintris.product.entity.ReserveType;
import com.dothis.fintris.product.repository.ProductRepository;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductStoreTest {

    @Mock ProductRepository productRepository;
    @InjectMocks ProductStore productStore;

    private static Product product(String code, String rate) {
        return Product.builder().type(ProductType.SAVINGS).sector(ProductSector.BANK).finCoNo("0010001").finPrdtCd(code).institution("우리은행")
                .name("적금 " + code).termMonths(12).rateType(RateType.SIMPLE).reserveType(ReserveType.FIXED)
                .baseRate(new BigDecimal(rate)).baseDate(LocalDate.of(2026, 12, 1)).build();
    }

    @Test
    @DisplayName("같은 상품은 금리를 고치고, 새 상품은 넣고, 공시에서 빠진 상품은 지운다")
    void replaceAll() {
        Product kept = product("A", "2.50");
        Product gone = product("B", "3.00");
        when(productRepository.findAllByType(ProductType.SAVINGS)).thenReturn(List.of(kept, gone));
        Product fresh = product("C", "3.10");

        ProductStore.Result result = productStore.replaceAll(ProductType.SAVINGS, List.of(product("A", "2.80"), fresh));

        assertThat(kept.getBaseRate()).isEqualByComparingTo("2.80");
        verify(productRepository).saveAll(List.of(fresh));
        verify(productRepository).deleteAll(List.of(gone));
        assertThat(result).isEqualTo(new ProductStore.Result(1, 1, 1));
    }
}
