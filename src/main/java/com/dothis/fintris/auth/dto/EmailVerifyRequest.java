package com.dothis.fintris.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@Schema(description = "이메일 인증번호 확인 요청")
public record EmailVerifyRequest(
        @Schema(description = "가입한 이메일", example = "user@example.com")
        @NotBlank @Email String email,

        @Schema(description = "메일로 받은 6자리 인증번호", example = "123456")
        @NotBlank @Pattern(regexp = "\\d{6}") String code
) {
}
