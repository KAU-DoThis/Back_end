package com.dothis.fintris.product.service;

import com.dothis.fintris.product.entity.ProductPurpose;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InstitutionLabelTest {

    @Test
    @DisplayName("공시의 법인 표기를 떼고 앞 두 글자를 배지로 쓴다")
    void displayName() {
        assertThat(InstitutionLabel.displayName("주식회사 카카오뱅크")).isEqualTo("카카오뱅크");
        assertThat(InstitutionLabel.displayName("토스뱅크 주식회사")).isEqualTo("토스뱅크");
        assertThat(InstitutionLabel.displayName("농협은행주식회사")).isEqualTo("농협은행");
        assertThat(InstitutionLabel.badgeText("주식회사 카카오뱅크")).isEqualTo("카카");
        assertThat(InstitutionLabel.badgeText("우리은행")).isEqualTo("우리");
    }

    @Test
    @DisplayName("같은 금융사는 늘 같은 배지 색이다")
    void sameColor() {
        assertThat(InstitutionLabel.badgeColor("0010001")).isEqualTo(InstitutionLabel.badgeColor("0010001"));
        assertThat(InstitutionLabel.COLORS).contains(InstitutionLabel.badgeColor("0015130"));
    }

    @Test
    @DisplayName("CODEF 은행 코드를 금융감독원 금융사 코드로 바꾼다. 모르는 기관은 null")
    void codefToFss() {
        assertThat(InstitutionLabel.toFssCode("0004")).isEqualTo("0010927");
        assertThat(InstitutionLabel.toFssCode("0301")).isNull();
    }

    @Test
    @DisplayName("블록·상품 이름의 키워드로 목적을 찾고, 없으면 비워 둔다")
    void detectPurpose() {
        assertThat(ProductPurpose.detect("제주도 여행")).contains(ProductPurpose.TRAVEL);
        assertThat(ProductPurpose.detect("여행스케치_남도투어적금")).contains(ProductPurpose.TRAVEL);
        assertThat(ProductPurpose.detect("뽀삐 강아지 병원비")).contains(ProductPurpose.PET);
        assertThat(ProductPurpose.detect("전세 보증금")).contains(ProductPurpose.HOME);
        // "아이사랑"의 "이사"를 이사 자금으로 보지 않는다
        assertThat(ProductPurpose.detect("WELCOME 아이사랑 정기적금")).contains(ProductPurpose.CHILD);
        assertThat(ProductPurpose.detect("부자되기")).isEmpty();
        assertThat(ProductPurpose.detect("우리SUPER주거래적금")).isEmpty();
    }
}
