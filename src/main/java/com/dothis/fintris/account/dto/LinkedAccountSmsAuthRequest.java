package com.dothis.fintris.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@Schema(description = "문자 인증번호 제출 요청")
public record LinkedAccountSmsAuthRequest(
        @Schema(description = "금융기관이 문자로 보낸 인증번호", example = "123456")
        @NotBlank @Pattern(regexp = "\\d{4,8}", message = "인증번호는 숫자 4~8자리여야 합니다.") String smsAuthNo
) {
}
