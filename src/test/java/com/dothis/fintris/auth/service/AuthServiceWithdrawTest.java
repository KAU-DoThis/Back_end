package com.dothis.fintris.auth.service;

import com.dothis.fintris.account.service.LinkedAccountService;
import com.dothis.fintris.auth.code.AuthErrorCode;
import com.dothis.fintris.auth.dto.WithdrawRequest;
import com.dothis.fintris.auth.repository.RefreshTokenRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceWithdrawTest {

    @Mock UserRepository userRepository;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock LinkedAccountService linkedAccountService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock ObjectProvider<AuthService> self;
    @InjectMocks AuthService service;

    private User user(AuthProvider provider, String password) {
        return User.builder().email("user@example.com").password(password).authProvider(provider).build();
    }

    @Test
    @DisplayName("비밀번호가 맞으면 토큰을 모두 지우고 탈퇴 시각을 남긴 뒤 연동을 끊는다")
    void withdraw() {
        User user = user(AuthProvider.EMAIL, "hash");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);
        when(self.getObject()).thenReturn(service);

        service.withdraw(1L, new WithdrawRequest("pw"));

        InOrder inOrder = inOrder(refreshTokenRepository, linkedAccountService);
        inOrder.verify(refreshTokenRepository).deleteAllByUserId(1L);
        inOrder.verify(linkedAccountService).unlinkAll(1L);
        assertThat(user.getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("연동 해제가 실패해도 탈퇴는 끝난다")
    void unlinkFailureStillWithdraws() {
        User user = user(AuthProvider.KAKAO, null);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(self.getObject()).thenReturn(service);
        doThrow(new RuntimeException("db")).when(linkedAccountService).unlinkAll(1L);

        service.withdraw(1L, null);

        assertThat(user.getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("이메일 가입자가 비밀번호를 안 보내거나 틀리면 AUTH_INVALID_CREDENTIALS, 아무것도 지우지 않는다")
    void wrongPassword() {
        User user = user(AuthProvider.EMAIL, "hash");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        when(self.getObject()).thenReturn(service);

        assertThatThrownBy(() -> service.withdraw(1L, null))
                .isInstanceOfSatisfying(GeneralException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AuthErrorCode.AUTH_INVALID_CREDENTIALS));
        assertThat(user.getFailedLoginCount()).isEqualTo(1);
        verifyNoInteractions(linkedAccountService);
        verify(refreshTokenRepository, never()).deleteAllByUserId(any());
        assertThat(user.getDeletedAt()).isNull();
    }

    @Test
    @DisplayName("소셜 가입자는 비밀번호 없이 탈퇴한다")
    void social() {
        User user = user(AuthProvider.KAKAO, null);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(self.getObject()).thenReturn(service);

        service.withdraw(1L, null);

        verify(linkedAccountService).unlinkAll(1L);
        assertThat(user.getDeletedAt()).isNotNull();
    }
}
