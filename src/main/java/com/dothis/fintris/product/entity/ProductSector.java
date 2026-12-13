package com.dothis.fintris.product.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;

// 금융감독원 공시의 권역
@Getter
@AllArgsConstructor
public enum ProductSector {
    BANK("020000", "은행"),
    SAVINGS_BANK("030300", "저축은행");

    private final String topFinGrpNo;
    private final String label;
}
