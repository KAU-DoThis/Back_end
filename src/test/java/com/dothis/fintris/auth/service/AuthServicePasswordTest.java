package com.dothis.fintris.auth.service;

import com.dothis.fintris.auth.code.AuthErrorCode;
import com.dothis.fintris.auth.dto.PasswordChangeRequest;
import com.dothis.fintris.auth.repository.RefreshTokenRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServicePasswordTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @InjectMocks AuthService service;

    private User user(AuthProvider provider, String password) {
        return User.builder().email("user@example.com").password(password).authProvider(provider).build();
    }

    @Test
    @DisplayName("지금 비밀번호가 맞으면 새 비밀번호로 바꾼다")
    void change() {
        User user = user(AuthProvider.EMAIL, "old-hash");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("old", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("newPassword")).thenReturn("new-hash");

        service.changePassword(1L, new PasswordChangeRequest("old", "newPassword"));

        assertThat(user.getPassword()).isEqualTo("new-hash");
        verify(refreshTokenRepository).deleteAllByUserId(1L);
    }

    @Test
    @DisplayName("지금 비밀번호가 틀리면 AUTH_INVALID_CREDENTIALS")
    void wrongCurrent() {
        User user = user(AuthProvider.EMAIL, "old-hash");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "old-hash")).thenReturn(false);

        assertThatThrownBy(() -> service.changePassword(1L, new PasswordChangeRequest("wrong", "newPassword")))
                .isInstanceOfSatisfying(GeneralException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AuthErrorCode.AUTH_INVALID_CREDENTIALS));
        assertThat(user.getPassword()).isEqualTo("old-hash");
        assertThat(user.getFailedLoginCount()).isEqualTo(1);
        verify(refreshTokenRepository, never()).deleteAllByUserId(any());
    }

    @Test
    @DisplayName("5번 틀리면 잠겨서 맞는 비밀번호여도 AUTH_ACCOUNT_LOCKED")
    void lockedAfterFailures() {
        User user = user(AuthProvider.EMAIL, "old-hash");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "old-hash")).thenReturn(false);
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.changePassword(1L, new PasswordChangeRequest("wrong", "newPassword")))
                    .isInstanceOf(GeneralException.class);
        }

        assertThatThrownBy(() -> service.changePassword(1L, new PasswordChangeRequest("old", "newPassword")))
                .isInstanceOfSatisfying(GeneralException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AuthErrorCode.AUTH_ACCOUNT_LOCKED));
        assertThat(user.getPassword()).isEqualTo("old-hash");
    }

    @Test
    @DisplayName("소셜 가입자는 AUTH_SOCIAL_USER_NO_PASSWORD")
    void social() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(AuthProvider.KAKAO, null)));

        assertThatThrownBy(() -> service.changePassword(1L, new PasswordChangeRequest("any", "newPassword")))
                .isInstanceOfSatisfying(GeneralException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AuthErrorCode.AUTH_SOCIAL_USER_NO_PASSWORD));
    }
}
