package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.dto.CodefPublicKeyResponse;
import com.dothis.fintris.global.config.properties.CodefProperties;
import com.dothis.fintris.global.exception.GeneralException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// 앱이 금융기관 비밀번호를 암호화할 CODEF 공개키를 내려준다 (F-19, API 명세 v4 [TBD] 공개키 전달 방식)
// 서버가 CODEF에 요청하는 계정의 키여야 CODEF가 풀 수 있어서(다르면 CF-04020) 서버 설정 값을 그대로 쓴다
@Service
@RequiredArgsConstructor
public class CodefPublicKeyService {

    private final CodefProperties codefProperties;

    public CodefPublicKeyResponse publicKey() {
        String key = normalize(codefProperties.getPublicKey());
        if (key.isEmpty()) {
            throw GeneralException.of(AccountErrorCode.LINK_PUBLIC_KEY_UNAVAILABLE);
        }
        return new CodefPublicKeyResponse(key);
    }

    // .env에 PEM 머리글·따옴표·줄바꿈이 섞여 있어도 Base64 한 줄로 맞춘다
    static String normalize(String key) {
        if (key == null) {
            return "";
        }
        return key.replaceAll("-----[A-Z ]+-----", "").replaceAll("[\"'\\s]", "");
    }
}
