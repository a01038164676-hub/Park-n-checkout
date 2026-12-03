package com.pnc.auth;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;

import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@Component
public class JwtProvider {

    public static final String TOKEN_ACCESS = "access";
    public static final String TOKEN_REFRESH = "refresh";

    private final SecretKey key;
    private final long accessMinutes;
    private final long refreshDays;

    public JwtProvider(PncProperties props) {
        String secret = props.getJwt().getSecret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            // HS256 은 32바이트 이상 키가 필요 - 짧으면 안전하게 늘려서 사용
            secret = (secret == null ? "" : secret) + "-pnc-default-padding-0123456789abcdefghijklmnop";
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessMinutes = props.getJwt().getAccessTokenMinutes();
        this.refreshDays = props.getJwt().getRefreshTokenDays();
    }

    public String createAccessToken(AuthPrincipal p) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(p.id())
                .claim("typ", p.type())
                .claim("sid", p.sessionId())
                .claim("tt", TOKEN_ACCESS)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessMinutes, ChronoUnit.MINUTES)))
                .signWith(key)
                .compact();
    }

    public String createRefreshToken(AuthPrincipal p) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(p.id())
                .claim("typ", p.type())
                .claim("sid", p.sessionId())
                .claim("tt", TOKEN_REFRESH)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(refreshDays, ChronoUnit.DAYS)))
                .signWith(key)
                .compact();
    }

    public long getAccessExpiresInSeconds() {
        return accessMinutes * 60;
    }

    public long getRefreshDays() {
        return refreshDays;
    }

    /** 토큰을 검증하고 주체를 반환. 실패 시 INVALID_TOKEN */
    public AuthPrincipal parse(String token, String expectedTokenType) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            String tt = claims.get("tt", String.class);
            if (!expectedTokenType.equals(tt)) {
                throw new BusinessException(ErrorCode.INVALID_TOKEN);
            }
            return new AuthPrincipal(claims.get("typ", String.class), claims.getSubject(), claims.get("sid", String.class));
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
    }
}
