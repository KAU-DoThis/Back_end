package com.dothis.fintris.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "회원 탈퇴 요청")
public record WithdrawRequest(
        @Schema(description = "비밀번호. 이메일 가입자만 보낸다", example = "password1234")
        String password
) {
}
