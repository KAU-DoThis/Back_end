package com.dothis.fintris.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "가입·이메일 인증 응답")
public record EmailResponse(
        @Schema(description = "이메일", example = "user@example.com")
        String email
) {
}
