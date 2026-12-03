package com.pnc.auth;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.pnc.common.BusinessException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authorization: Bearer {accessToken} 헤더를 검사해 SecurityContext 에 AuthPrincipal 을 넣습니다.
 * 토큰이 없거나 잘못되면 인증 없이 통과 -> 보호된 API 는 SecurityConfig 의 EntryPoint 가 401 응답.
 * (Spring Bean 으로 등록하지 않고 SecurityConfig 에서 직접 생성 - 서블릿 필터 중복 등록 방지)
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtProvider jwtProvider;
    private final LoginSessionRepository loginSessionRepository;

    public JwtAuthenticationFilter(JwtProvider jwtProvider, LoginSessionRepository loginSessionRepository) {
        this.jwtProvider = jwtProvider;
        this.loginSessionRepository = loginSessionRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7).trim();
            try {
                AuthPrincipal principal = jwtProvider.parse(token, JwtProvider.TOKEN_ACCESS);
                boolean sessionOk = principal.sessionId() != null && loginSessionRepository.findById(principal.sessionId())
                        .map(LoginSession::isUsable)
                        .orElse(false);
                if (sessionOk) {
                    UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                            principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.type())));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } catch (BusinessException e) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
