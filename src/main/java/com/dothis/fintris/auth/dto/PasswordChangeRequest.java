package com.dothis.fintris.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;

@Schema(description = "비밀번호 변경 요청")
public record PasswordChangeRequest(
        @Schema(description = "지금 비밀번호", example = "password1234")
        @NotBlank String currentPassword,

        @Schema(description = "새 비밀번호(8~64자, UTF-8 72바이트 이하)", example = "newPassword1234")
        @NotBlank @Size(min = 8, max = 64) String newPassword
) {

    // 가입과 같은 규칙: BCrypt는 72바이트까지만 처리한다
    @Schema(hidden = true)
    @AssertTrue(message = "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.")
    public boolean isNewPasswordWithinBcryptLimit() {
        return newPassword == null || newPassword.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
