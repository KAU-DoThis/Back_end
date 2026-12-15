package com.dothis.fintris.auth.service;

import com.dothis.fintris.account.service.LinkedAccountService;
import com.dothis.fintris.auth.client.KakaoApiClient;
import com.dothis.fintris.auth.code.AuthErrorCode;
import com.dothis.fintris.auth.dto.EmailResponse;
import com.dothis.fintris.auth.dto.EmailVerifyRequest;
import com.dothis.fintris.auth.dto.KakaoLoginResponse;
import com.dothis.fintris.auth.dto.LoginRequest;
import com.dothis.fintris.auth.dto.PasswordChangeRequest;
import com.dothis.fintris.auth.dto.SignupRequest;
import com.dothis.fintris.auth.dto.TokenResponse;
import com.dothis.fintris.auth.dto.WithdrawRequest;
import com.dothis.fintris.auth.entity.RefreshToken;
import com.dothis.fintris.auth.entity.SocialAccount;
import com.dothis.fintris.auth.mail.VerificationMailRequested;
import com.dothis.fintris.auth.repository.RefreshTokenRepository;
import com.dothis.fintris.auth.repository.SocialAccountRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.global.security.JwtTokenProvider;
import com.dothis.fintris.user.code.UserErrorCode;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AuthService {

    private static final int MAX_LOGIN_FAILURES = 5;
    private static final long LOCK_MINUTES = 10;

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final KakaoApiClient kakaoApiClient;
    private final LinkedAccountService linkedAccountService;
    private final ObjectProvider<AuthService> self; // 프록시를 거쳐 트랜잭션을 적용하기 위해 사용
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final EmailVerificationCodeStore verificationCodeStore;

    // 토큰은 주지 않고 인증번호 메일만 보낸다. 인증한 뒤 로그인해야 토큰을 받는다
    @Transactional
    public EmailResponse signup(SignupRequest request) {
        String email = normalize(request.email());
        if (userRepository.findByEmail(email).isPresent()) {
            throw GeneralException.of(AuthErrorCode.AUTH_EMAIL_DUPLICATED);
        }
        User user = userRepository.save(User.builder()
                .email(email)
                .password(passwordEncoder.encode(request.password()))
                .authProvider(AuthProvider.EMAIL)
                .build());
        requestVerificationMail(user);
        return new EmailResponse(email);
    }

    // 번호가 만료됐거나 5번 틀렸으면 로그인을 시도해 새 번호를 받는다
    // 없는 이메일도 틀린 번호와 같은 응답을 줘서 가입 여부가 드러나지 않게 한다
    @Transactional
    public EmailResponse verifyEmail(EmailVerifyRequest request) {
        User user = userRepository.findByEmail(normalize(request.email()))
                .filter(u -> u.getDeletedAt() == null && u.getAuthProvider() == AuthProvider.EMAIL)
                .orElseThrow(() -> GeneralException.of(AuthErrorCode.AUTH_VERIFY_CODE_INVALID));
        if (user.isEmailVerified()) {
            return new EmailResponse(user.getEmail());
        }
        switch (verificationCodeStore.check(user.getId(), request.code(), LocalDateTime.now())) {
            case MATCHED -> user.verifyEmail();
            case WRONG -> throw GeneralException.of(AuthErrorCode.AUTH_VERIFY_CODE_INVALID);
            case EXPIRED -> throw GeneralException.of(AuthErrorCode.AUTH_VERIFY_CODE_EXPIRED);
        }
        return new EmailResponse(user.getEmail());
    }

    // 실패 횟수 기록이 예외로 롤백되지 않도록 GeneralException은 롤백에서 제외한다
    @Transactional(noRollbackFor = GeneralException.class)
    public TokenResponse login(LoginRequest request) {
        LocalDateTime now = LocalDateTime.now();
        // 이메일 존재 여부가 드러나지 않도록 없는 계정도 비밀번호 불일치와 같은 응답을 준다
        User user = userRepository.findByEmail(normalize(request.email()))
                .filter(u -> u.getDeletedAt() == null && u.getAuthProvider() == AuthProvider.EMAIL)
                .orElseThrow(() -> GeneralException.of(AuthErrorCode.AUTH_INVALID_CREDENTIALS));

        if (user.isLocked(now)) {
            throw GeneralException.of(AuthErrorCode.AUTH_ACCOUNT_LOCKED);
        }
        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            user.recordLoginFailure(now, MAX_LOGIN_FAILURES, LOCK_MINUTES);
            throw GeneralException.of(AuthErrorCode.AUTH_INVALID_CREDENTIALS);
        }
        // 비밀번호가 맞을 때만 알려 준다. 메일을 못 받았거나 번호가 만료된 경우를 위해 새 번호를 보낸다
        if (!user.isEmailVerified()) {
            user.clearLoginFailures();
            requestVerificationMail(user);
            throw GeneralException.of(AuthErrorCode.AUTH_EMAIL_NOT_VERIFIED);
        }
        user.recordLoginSuccess(now);
        return issueTokens(user);
    }

    // 메일은 트랜잭션이 커밋된 뒤 VerificationMailSender가 보낸다
    private void requestVerificationMail(User user) {
        eventPublisher.publishEvent(new VerificationMailRequested(
                user.getEmail(), verificationCodeStore.issue(user.getId(), LocalDateTime.now())));
    }

    // 카카오 API 호출 동안 DB 트랜잭션을 잡고 있지 않도록 트랜잭션 밖에서 조회한 뒤 저장만 트랜잭션으로 처리한다
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public KakaoLoginResponse loginKakao(String kakaoAccessToken) {
        KakaoApiClient.KakaoUserInfo kakaoUser = kakaoApiClient.getUserInfo(kakaoAccessToken);
        return self.getObject().completeLoginKakao(kakaoUser);
    }

    @Transactional
    public KakaoLoginResponse completeLoginKakao(KakaoApiClient.KakaoUserInfo kakaoUser) {
        LocalDateTime now = LocalDateTime.now();
        SocialAccount existing = socialAccountRepository
                .findByProviderAndProviderUserId(AuthProvider.KAKAO, kakaoUser.providerUserId())
                .orElse(null);
        if (existing != null) {
            User user = existing.getUser();
            if (user.getDeletedAt() != null) {
                throw GeneralException.of(UserErrorCode.USER_NOT_FOUND);
            }
            user.recordLoginSuccess(now);
            return toKakaoResponse(issueTokens(user), false);
        }

        if (kakaoUser.email() == null || kakaoUser.email().isBlank()) {
            throw GeneralException.of(AuthErrorCode.AUTH_KAKAO_EMAIL_REQUIRED);
        }
        String email = normalize(kakaoUser.email());
        // 같은 이메일의 기존 계정과는 자동으로 합치지 않는다(계정 탈취 방지)
        if (userRepository.findByEmail(email).isPresent()) {
            throw GeneralException.of(AuthErrorCode.AUTH_EMAIL_DUPLICATED);
        }
        User user = userRepository.save(User.builder()
                .email(email)
                .authProvider(AuthProvider.KAKAO)
                .emailVerified(true) // 카카오가 확인한 이메일이다
                .build());
        socialAccountRepository.save(SocialAccount.builder()
                .user(user)
                .provider(AuthProvider.KAKAO)
                .providerUserId(kakaoUser.providerUserId())
                .build());
        user.recordLoginSuccess(now);
        return toKakaoResponse(issueTokens(user), true);
    }

    // 사용한 리프레시 토큰은 폐기하고 새로 발급한다(재사용 방지)
    @Transactional
    public TokenResponse reissue(String refreshToken) {
        Claims claims = jwtTokenProvider.parseOrNull(refreshToken);
        if (claims == null || !jwtTokenProvider.isType(claims, JwtTokenProvider.TOKEN_TYPE_REFRESH)
                || refreshTokenRepository.deleteByToken(hash(refreshToken)) == 0) {
            throw GeneralException.of(AuthErrorCode.AUTH_INVALID_REFRESH_TOKEN);
        }
        User user = userRepository.findById(jwtTokenProvider.getUserId(claims))
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        return issueTokens(user);
    }

    // 이미 폐기됐거나 없는 토큰이어도 성공으로 처리한다
    @Transactional
    public void logout(String refreshToken) {
        refreshTokenRepository.deleteByToken(hash(refreshToken));
    }

    // 실패 횟수 기록이 예외로 롤백되지 않도록 GeneralException은 롤백에서 제외한다
    @Transactional(noRollbackFor = GeneralException.class)
    public void changePassword(Long userId, PasswordChangeRequest request) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        if (user.getAuthProvider() != AuthProvider.EMAIL) {
            throw GeneralException.of(AuthErrorCode.AUTH_SOCIAL_USER_NO_PASSWORD);
        }
        checkPassword(user, request.currentPassword());
        user.changePassword(passwordEncoder.encode(request.newPassword()));
        // 다른 기기(탈취됐을 수 있는 토큰 포함) 로그인을 끊는다. 이 기기도 액세스 토큰이 만료되면 다시 로그인한다
        refreshTokenRepository.deleteAllByUserId(userId);
    }

    // 탈퇴 전 확인. 실패 횟수를 남겨야 해서 트랜잭션 안에서 하고, GeneralException은 롤백에서 제외한다
    @Transactional(noRollbackFor = GeneralException.class)
    public void checkWithdrawPassword(Long userId, WithdrawRequest request) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        if (user.getAuthProvider() == AuthProvider.EMAIL) {
            checkPassword(user, request == null ? null : request.password());
        }
    }

    // 로그인과 같은 실패 횟수·잠금을 쓴다. 액세스 토큰만 가진 사람이 비밀번호를 계속 시도하지 못하게 한다
    private void checkPassword(User user, String rawPassword) {
        LocalDateTime now = LocalDateTime.now();
        if (user.isLocked(now)) {
            throw GeneralException.of(AuthErrorCode.AUTH_ACCOUNT_LOCKED);
        }
        if (rawPassword == null || !passwordEncoder.matches(rawPassword, user.getPassword())) {
            user.recordLoginFailure(now, MAX_LOGIN_FAILURES, LOCK_MINUTES);
            throw GeneralException.of(AuthErrorCode.AUTH_INVALID_CREDENTIALS);
        }
        user.clearLoginFailures();
    }

    // CODEF 해제 동안 DB 트랜잭션을 잡고 있지 않도록 확인·기록은 각각 트랜잭션으로, 해제는 트랜잭션 밖에서 한다
    // 거래·블록 등 데이터는 30일 뒤 지운다 (API 명세 v4 1장)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void withdraw(Long userId, WithdrawRequest request) {
        self.getObject().checkWithdrawPassword(userId, request);
        // 탈퇴를 먼저 기록한다. 연동 해제가 실패해도 탈퇴는 끝나고, 남은 연동은 삭제 스케줄러가 지우기 전에 다시 해제한다
        self.getObject().completeWithdraw(userId);
        try {
            linkedAccountService.unlinkAll(userId);
        } catch (RuntimeException e) {
            log.warn("탈퇴 중 연동 해제 실패, 삭제 때 다시 해제합니다. userId={}, type={}", userId, e.getClass().getSimpleName());
        }
    }

    @Transactional
    public void completeWithdraw(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        refreshTokenRepository.deleteAllByUserId(userId);
        user.withdraw(LocalDateTime.now());
    }

    private TokenResponse issueTokens(User user) {
        String accessToken = jwtTokenProvider.createAccessToken(user.getId());
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId());
        LocalDateTime now = LocalDateTime.now();
        // 만료된 행이 계속 쌓이지 않게 새로 발급할 때 이 사용자의 지난 토큰을 지운다
        refreshTokenRepository.deleteExpiredByUserId(user.getId(), now);
        refreshTokenRepository.save(RefreshToken.builder()
                .user(user)
                .token(hash(refreshToken))
                .expiresAt(now.plusSeconds(jwtTokenProvider.getRefreshExpMs() / 1000))
                .build());
        return new TokenResponse(accessToken, refreshToken);
    }

    private static KakaoLoginResponse toKakaoResponse(TokenResponse tokens, boolean isNewUser) {
        return new KakaoLoginResponse(tokens.accessToken(), tokens.refreshToken(), isNewUser);
    }

    // DB가 유출돼도 토큰을 그대로 쓸 수 없게 SHA-256 해시만 저장한다
    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
