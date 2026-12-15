package com.dothis.fintris.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "연동 비밀번호 암호화용 CODEF 공개키")
public record CodefPublicKeyResponse(
        @Schema(description = "PEM 머리글·줄바꿈 없는 Base64 (X.509 SubjectPublicKeyInfo)", example = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA...IDAQAB")
        String publicKey
) {
}
