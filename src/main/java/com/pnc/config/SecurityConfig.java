package com.pnc.config;

import java.nio.charset.StandardCharsets;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.auth.JwtAuthenticationFilter;
import com.pnc.auth.JwtProvider;
import com.pnc.auth.LoginSessionRepository;
import com.pnc.common.ApiResponse;
import com.pnc.common.ErrorCode;

import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtProvider jwtProvider,
                                                   LoginSessionRepository loginSessionRepository,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Spring Security 기본값(X-Frame-Options: DENY)은 같은 사이트 안의 iframe 도 막아
                // 지도 연결 진단 화면(map-check.html)이 지도를 띄워 보지 못하므로 같은 사이트 iframe 은 허용
                .headers(h -> h.frameOptions(f -> f.sameOrigin()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 정적 페이지
                        .requestMatchers("/", "/index.html", "/login.html", "/signup.html", "/guest.html",
                                "/find.html", "/find-id.html", "/find-pw.html",
                                "/main.html", "/reserve.html", "/my.html", "/my-history.html", "/settings.html", "/map-check.html", "/data-check.html",
                                "/billing-success.html", "/billing-fail.html",
                                "/css/**", "/js/**", "/img/**", "/favicon.ico", "/error").permitAll()
                        // 공개 API
                        .requestMatchers("/auth/login", "/auth/signup", "/auth/refresh",
                                "/auth/guest/sms/send", "/auth/find/**", "/auth/password/**").permitAll()
                        .requestMatchers("/common/**").permitAll()
                        .requestMatchers("/parking/**").permitAll()
                        // 그 외(예약/결제/회원/관리)는 로그인 필요
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                writeError(res, objectMapper, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((req, res, ex) ->
                                writeError(res, objectMapper, HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN)))
                .addFilterBefore(new JwtAuthenticationFilter(jwtProvider, loginSessionRepository),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void writeError(HttpServletResponse res, ObjectMapper om, int status, ErrorCode code)
            throws java.io.IOException {
        res.setStatus(status);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write(om.writeValueAsString(ApiResponse.fail(code.name(), code.getMessage(), null)));
    }
}
