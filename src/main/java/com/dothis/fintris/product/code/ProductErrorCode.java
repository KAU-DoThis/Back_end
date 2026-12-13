package com.dothis.fintris.product.code;

import com.dothis.fintris.global.api.code.BaseErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum ProductErrorCode implements BaseErrorCode {
    PRODUCT_TYPE_UNSUPPORTED(HttpStatus.BAD_REQUEST, "PRODUCT_TYPE_UNSUPPORTED", "지금은 적금(SAVINGS)만 비교할 수 있습니다."),
    PRODUCT_BLOCK_UNSUPPORTED(HttpStatus.BAD_REQUEST, "PRODUCT_BLOCK_UNSUPPORTED", "고정지출형 블록은 상품을 비교하지 않습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
