package com.dothis.fintris.global.security;

import com.dothis.fintris.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            Claims claims = jwtTokenProvider.parseOrNull(header.substring(BEARER_PREFIX.length()).trim());
            // ACCESS 토큰만 인증으로 인정한다. 실패 시 인증 없이 넘기고 401은 EntryPoint가 처리한다
            // 탈퇴하면 리프레시 토큰만 지워지고 액세스 토큰은 만료 전까지 남아서, 탈퇴한(또는 지워진) 사용자는 여기서 막는다
            if (claims != null && jwtTokenProvider.isType(claims, JwtTokenProvider.TOKEN_TYPE_ACCESS)) {
                Long userId = jwtTokenProvider.getUserId(claims);
                if (userRepository.existsByIdAndDeletedAtIsNull(userId)) {
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(userId, null, List.of()));
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
