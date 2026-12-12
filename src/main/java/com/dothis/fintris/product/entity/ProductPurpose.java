package com.dothis.fintris.product.entity;

import lombok.Getter;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

// 돈을 모으는 목적 (F-24). 블록 이름이나 상품 이름에 키워드가 있으면 그 목적으로 본다
// 사용자가 고르거나 초불이가 대화에서 알아낸 목적이 있으면 그쪽이 먼저다
@Getter
public enum ProductPurpose {
    TRAVEL("여행", List.of("여행", "투어", "트래블", "travel", "휴가")),
    HOME("내 집", List.of("내집", "내 집", "집마련", "집 마련", "주택", "전세", "보증금", "청약", "이사 자금", "마이홈")),
    PET("반려동물", List.of("반려", "펫", "강아지", "고양이", "댕댕", "냥이")),
    CHILD("자녀", List.of("자녀", "육아", "아기", "아이적금", "아이 적금", "우리아이", "키즈", "꿈나무", "아이사랑", "아이행복", "아이키움")),
    WEDDING("결혼", List.of("결혼", "웨딩", "신혼", "예식")),
    CAR("자동차", List.of("자동차", "드림카", "차 사기", "차사기", "운전"));

    private final String label;
    private final List<String> keywords;

    ProductPurpose(String label, List<String> keywords) {
        this.label = label;
        this.keywords = keywords;
    }

    public static Optional<ProductPurpose> detect(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(purpose -> purpose.keywords.stream().anyMatch(lower::contains))
                .findFirst();
    }
}
