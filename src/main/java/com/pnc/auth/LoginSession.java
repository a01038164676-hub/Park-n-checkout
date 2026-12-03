package com.pnc.auth;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 로그인 세션 (ERD: LOGIN_SESSION). user_id / guest_id 중 하나만 값이 들어갑니다. */
@Entity
@Table(name = "login_session")
public class LoginSession {

    @Id
    @Column(name = "session_id", length = 64)
    private String sessionId;

    @Column(name = "user_id", length = 20)
    private String userId;

    @Column(name = "guest_id")
    private Long guestId;

    /** USER / GUEST */
    @Column(name = "login_type", length = 10, nullable = false)
    private String loginType;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    protected LoginSession() {
    }

    public static LoginSession forUser(String sessionId, String userId, LocalDateTime expiresAt) {
        LoginSession s = new LoginSession();
        s.sessionId = sessionId;
        s.userId = userId;
        s.loginType = "USER";
        s.createdAt = LocalDateTime.now();
        s.expiresAt = expiresAt;
        s.active = true;
        return s;
    }

    public static LoginSession forGuest(String sessionId, Long guestId, LocalDateTime expiresAt) {
        LoginSession s = new LoginSession();
        s.sessionId = sessionId;
        s.guestId = guestId;
        s.loginType = "GUEST";
        s.createdAt = LocalDateTime.now();
        s.expiresAt = expiresAt;
        s.active = true;
        return s;
    }

    public boolean isUsable() {
        return active && expiresAt.isAfter(LocalDateTime.now());
    }

    public void deactivate() {
        this.active = false;
    }

    public String getSessionId() { return sessionId; }
    public String getUserId() { return userId; }
    public Long getGuestId() { return guestId; }
    public String getLoginType() { return loginType; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public boolean isActive() { return active; }
}
