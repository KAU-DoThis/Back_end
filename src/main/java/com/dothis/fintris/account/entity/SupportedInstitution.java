package com.dothis.fintris.account.entity;

import lombok.Getter;
import lombok.AllArgsConstructor;

import java.util.Arrays;
import java.util.Optional;

// 아이디·비밀번호 로그인으로 연동할 수 있는 금융기관 (CODEF 기관코드)
// smsAuthRequired: 문자 인증번호가 필요한 기관. 앱 연동 화면에는 보이지 않고 서버(Swagger)에서만 연동한다
// withdrawAccountRequired: 조회할 때마다 출금계좌번호·비밀번호를 요구해 연동할 때 받은 값을 암호화해 두는 기관
@Getter
@AllArgsConstructor
public enum SupportedInstitution {

    IBK("0003", "기업은행", LinkedAccountType.BANK),
    KOOKMIN("0004", "국민은행", LinkedAccountType.BANK),
    NONGHYUP("0011", "농협은행", LinkedAccountType.BANK),
    WOORI("0020", "우리은행", LinkedAccountType.BANK, true, true),
    SC("0023", "SC제일은행", LinkedAccountType.BANK),
    CITI("0027", "씨티은행", LinkedAccountType.BANK),
    DAEGU("0031", "대구은행", LinkedAccountType.BANK),
    JEONBUK("0037", "전북은행", LinkedAccountType.BANK),
    KYONGNAM("0039", "경남은행", LinkedAccountType.BANK),
    SAEMAEUL("0045", "새마을금고", LinkedAccountType.BANK),
    POST("0071", "우체국", LinkedAccountType.BANK),
    HANA("0081", "KEB하나은행", LinkedAccountType.BANK),
    SHINHAN("0088", "신한은행", LinkedAccountType.BANK),

    KB_CARD("0301", "KB국민카드", LinkedAccountType.CARD),
    SAMSUNG_CARD("0303", "삼성카드", LinkedAccountType.CARD),
    NH_CARD("0304", "NH카드", LinkedAccountType.CARD),
    SHINHAN_CARD("0306", "신한카드", LinkedAccountType.CARD),
    WOORI_CARD("0309", "우리카드", LinkedAccountType.CARD),
    LOTTE_CARD("0311", "롯데카드", LinkedAccountType.CARD),
    JEONBUK_CARD("0315", "전북카드", LinkedAccountType.CARD);

    private final String code;
    private final String displayName;
    private final LinkedAccountType type;
    private final boolean smsAuthRequired;
    private final boolean withdrawAccountRequired;

    SupportedInstitution(String code, String displayName, LinkedAccountType type) {
        this(code, displayName, type, false, false);
    }

    public static Optional<SupportedInstitution> findByCode(String code) {
        return Arrays.stream(values())
                .filter(institution -> institution.code.equals(code))
                .findFirst();
    }
}
