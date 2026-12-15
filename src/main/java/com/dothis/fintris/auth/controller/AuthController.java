package com.dothis.fintris.auth.controller;

import com.dothis.fintris.auth.dto.EmailResponse;
import com.dothis.fintris.auth.dto.EmailVerifyRequest;
import com.dothis.fintris.auth.dto.KakaoLoginRequest;
import com.dothis.fintris.auth.dto.KakaoLoginResponse;
import com.dothis.fintris.auth.dto.LoginRequest;
import com.dothis.fintris.auth.dto.PasswordChangeRequest;
import com.dothis.fintris.auth.dto.RefreshTokenRequest;
import com.dothis.fintris.auth.dto.SignupRequest;
import com.dothis.fintris.auth.dto.TokenResponse;
import com.dothis.fintris.auth.dto.WithdrawRequest;
import com.dothis.fintris.auth.service.AuthService;
import com.dothis.fintris.global.api.ApiResponse;
import com.dothis.fintris.global.api.code.GeneralSuccessCode;
import com.dothis.fintris.global.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Auth", description = "가입 및 로그인 (F-17)")
@SecurityRequirements // 로그인 전에 쓰는 API라 Swagger에서 토큰을 붙이지 않는다
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "이메일 가입", description = "가입한 이메일로 6자리 인증번호를 보낸다. 토큰은 인증 후 로그인에서 받는다")
    @PostMapping("/signup")
    public ApiResponse<EmailResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.CREATED, authService.signup(request));
    }

    @Operation(summary = "이메일 인증",
            description = "메일로 받은 6자리 인증번호(10분)를 확인한다. 틀리면 AUTH_VERIFY_CODE_INVALID, "
                    + "만료됐거나 5번 틀리면 AUTH_VERIFY_CODE_EXPIRED이고 로그인하면 새 번호를 보낸다")
    @PostMapping("/verify-email")
    public ApiResponse<EmailResponse> verifyEmail(@Valid @RequestBody EmailVerifyRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, authService.verifyEmail(request));
    }

    @Operation(summary = "이메일 로그인", description = "5회 연속 실패하면 10분간 로그인할 수 없다. 인증 전 계정은 AUTH_EMAIL_NOT_VERIFIED이고 새 인증번호를 보낸다")
    @PostMapping("/login")
    public ApiResponse<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, authService.login(request));
    }

    @Operation(summary = "카카오 로그인", description = "앱에서 받은 카카오 액세스 토큰으로 로그인하고, 처음이면 가입한다")
    @PostMapping("/kakao")
    public ApiResponse<KakaoLoginResponse> kakaoLogin(@Valid @RequestBody KakaoLoginRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, authService.loginKakao(request.accessToken()));
    }

    @Operation(summary = "토큰 갱신", description = "리프레시 토큰은 한 번만 쓸 수 있고 새 토큰 쌍을 돌려준다")
    @PostMapping("/reissue")
    public ApiResponse<TokenResponse> reissue(@Valid @RequestBody RefreshTokenRequest request) {
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, authService.reissue(request.refreshToken()));
    }

    @Operation(summary = "로그아웃", description = "리프레시 토큰을 폐기한다")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@Valid @RequestBody RefreshTokenRequest request) {
        authService.logout(request.refreshToken());
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, null);
    }

    @Operation(summary = "비밀번호 변경", description = "이메일 가입자만. 소셜 가입자는 AUTH_SOCIAL_USER_NO_PASSWORD")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PatchMapping("/password")
    public ApiResponse<Void> changePassword(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody PasswordChangeRequest request) {
        authService.changePassword(userId, request);
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, null);
    }

    @Operation(summary = "회원 탈퇴",
            description = "이메일 가입자는 비밀번호를 보낸다. CODEF 연동 해제·토큰 전체 폐기는 바로 하고, 데이터는 30일 안에 지운다")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @DeleteMapping("/withdraw")
    public ApiResponse<Void> withdraw(
            @AuthenticationPrincipal Long userId,
            @RequestBody(required = false) WithdrawRequest request) {
        authService.withdraw(userId, request);
        return ApiResponse.onSuccess(GeneralSuccessCode.OK, null);
    }
}
