package com.dothis.fintris.auth.code;

import com.dothis.fintris.global.api.code.BaseErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum AuthErrorCode implements BaseErrorCode {
    AUTH_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "AUTH_UNAUTHORIZED", "인증이 필요합니다."),
    AUTH_EMAIL_DUPLICATED(HttpStatus.CONFLICT, "AUTH_EMAIL_DUPLICATED", "이미 가입된 이메일입니다."),
    AUTH_EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "AUTH_EMAIL_NOT_VERIFIED", "이메일 인증이 필요합니다. 인증번호를 다시 보냈습니다."),
    AUTH_VERIFY_CODE_INVALID(HttpStatus.BAD_REQUEST, "AUTH_VERIFY_CODE_INVALID", "인증번호가 올바르지 않습니다."),
    AUTH_VERIFY_CODE_EXPIRED(HttpStatus.BAD_REQUEST, "AUTH_VERIFY_CODE_EXPIRED", "인증번호가 만료됐거나 5번 틀렸습니다. 로그인하면 새 번호를 보냅니다."),
    AUTH_INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "AUTH_INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다."),
    AUTH_ACCOUNT_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "AUTH_ACCOUNT_LOCKED", "비밀번호를 5회 연속 틀려 10분간 로그인과 비밀번호 확인을 할 수 없습니다."),
    AUTH_INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "AUTH_INVALID_REFRESH_TOKEN", "유효하지 않은 리프레시 토큰입니다."),
    AUTH_KAKAO_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "AUTH_KAKAO_UNAUTHORIZED", "유효하지 않은 카카오 토큰입니다."),
    AUTH_KAKAO_API_FAILED(HttpStatus.BAD_GATEWAY, "AUTH_KAKAO_API_FAILED", "카카오 서버 응답에 실패했습니다."),
    AUTH_KAKAO_EMAIL_REQUIRED(HttpStatus.BAD_REQUEST, "AUTH_KAKAO_EMAIL_REQUIRED", "카카오 계정의 이메일 제공에 동의해야 합니다."),
    AUTH_SOCIAL_USER_NO_PASSWORD(HttpStatus.BAD_REQUEST, "AUTH_SOCIAL_USER_NO_PASSWORD", "소셜 로그인 계정은 비밀번호가 없습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
