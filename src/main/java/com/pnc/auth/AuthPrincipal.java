package com.pnc.auth;

/**
 * JWT 에서 꺼낸 로그인 주체. 컨트롤러에서 @AuthenticationPrincipal AuthPrincipal 로 받습니다.
 *
 * @param type      USER / GUEST
 * @param id        회원이면 user_id, 비회원이면 guest_id(문자열)
 * @param sessionId LOGIN_SESSION.session_id
 */
public record AuthPrincipal(String type, String id, String sessionId) {

    public boolean isUser() {
        return "USER".equals(type);
    }

    public boolean isGuest() {
        return "GUEST".equals(type);
    }

    public String userId() {
        return isUser() ? id : null;
    }

    public Long guestId() {
        return isGuest() ? Long.valueOf(id) : null;
    }
}
