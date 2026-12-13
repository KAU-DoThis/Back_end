package com.dothis.fintris.global.security;

import com.dothis.fintris.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock JwtTokenProvider jwtTokenProvider;
    @Mock UserRepository userRepository;
    @InjectMocks JwtAuthenticationFilter filter;

    private final Claims claims = Jwts.claims().subject("1").build();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void run() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer access-token");
        when(jwtTokenProvider.parseOrNull("access-token")).thenReturn(claims);
        when(jwtTokenProvider.isType(claims, JwtTokenProvider.TOKEN_TYPE_ACCESS)).thenReturn(true);
        when(jwtTokenProvider.getUserId(claims)).thenReturn(1L);
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    }

    @Test
    @DisplayName("탈퇴하지 않은 사용자의 액세스 토큰이면 인증한다")
    void activeUser() throws Exception {
        when(userRepository.existsByIdAndDeletedAtIsNull(1L)).thenReturn(true);

        run();

        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(1L);
    }

    @Test
    @DisplayName("탈퇴했거나 지워진 사용자면 토큰이 아직 유효해도 인증하지 않는다")
    void withdrawnUser() throws Exception {
        when(userRepository.existsByIdAndDeletedAtIsNull(1L)).thenReturn(false);

        run();

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
