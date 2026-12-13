package com.dothis.fintris.product.service;

import java.util.List;
import java.util.Map;

// 금융사 이름·배지 (F-24). 공시의 법인 표기("주식회사 카카오뱅크")를 읽기 좋게 줄이고,
// 같은 금융사는 늘 같은 배지 색을 쓴다. 로고는 각 금융사 상표라 쓰지 않는다
public final class InstitutionLabel {

    // FE 배지 색. 금융사 코드로 고르므로 순서를 바꾸면 금융사 색이 바뀐다
    static final List<String> COLORS = List.of(
            "#3B82F6", "#10B981", "#F59E0B", "#EF4444", "#8B5CF6", "#06B6D4", "#EC4899", "#84CC16");

    // CODEF 은행 코드 → 금융감독원 금융사 코드. "지금 쓰는 은행" 표시에만 쓴다
    static final Map<String, String> CODEF_TO_FSS = Map.of(
            "0003", "0010026", // 기업은행
            "0004", "0010927", // 국민은행
            "0011", "0013175", // 농협은행
            "0023", "0010002", // SC제일은행
            "0031", "0010016", // 대구은행(아이엠뱅크)
            "0037", "0010022", // 전북은행
            "0039", "0010024", // 경남은행
            "0081", "0013909", // 하나은행
            "0088", "0011625"  // 신한은행
    );

    private InstitutionLabel() {
    }

    public static String displayName(String institution) {
        return institution.replace("주식회사", "").trim();
    }

    // 이름 앞 두 글자 (띄어쓰기 빼고)
    public static String badgeText(String institution) {
        String name = displayName(institution).replace(" ", "");
        return name.length() <= 2 ? name : name.substring(0, 2);
    }

    public static String badgeColor(String finCoNo) {
        return COLORS.get(Math.floorMod(finCoNo.hashCode(), COLORS.size()));
    }

    public static String toFssCode(String codefInstitutionCode) {
        return CODEF_TO_FSS.get(codefInstitutionCode);
    }
}
