package com.dothis.fintris.saving.entity;

// 절약 후보 이유 (API 명세 v4 8장)
public enum SuggestionReason {
    INCREASED, // 지난달 같은 기간보다 늘었다
    REPEATED,  // 늘었고, 반복 소비(소비 분석 REPEAT)이기도 하다
    DUPLICATE  // 구독이 2개 이상 겹친다
}
