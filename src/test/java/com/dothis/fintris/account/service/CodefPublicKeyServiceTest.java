package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.global.config.properties.CodefProperties;
import com.dothis.fintris.global.exception.GeneralException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// F-19 연동용 CODEF 공개키 조회
class CodefPublicKeyServiceTest {

    private static CodefPublicKeyService service(String key) {
        CodefProperties properties = new CodefProperties();
        properties.setPublicKey(key);
        return new CodefPublicKeyService(properties);
    }

    @Test
    @DisplayName("PEM 머리글·줄바꿈·따옴표를 빼고 Base64 한 줄로 내려준다")
    void normalizesPem() {
        String pem = "\"-----BEGIN PUBLIC KEY-----\nMIIBIjAN\nBgkqhkiG\n-----END PUBLIC KEY-----\"";

        assertThat(service(pem).publicKey().publicKey()).isEqualTo("MIIBIjANBgkqhkiG");
        assertThat(service("MIIBIjANBgkqhkiG").publicKey().publicKey()).isEqualTo("MIIBIjANBgkqhkiG");
    }

    @Test
    @DisplayName("공개키가 설정되지 않았으면 503")
    void missingKey() {
        assertThatThrownBy(() -> service(" ").publicKey().publicKey())
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(AccountErrorCode.LINK_PUBLIC_KEY_UNAVAILABLE);
    }
}
