package com.pnc.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LoginSessionRepository extends JpaRepository<LoginSession, String> {

    /** 비밀번호를 바꾸면 그 회원의 다른 로그인 세션을 모두 끊는다 (keepSessionId 는 유지, null 이면 전부) */
    @Modifying
    @Query("update LoginSession s set s.active = false where s.userId = :userId "
            + "and (:keepSessionId is null or s.sessionId <> :keepSessionId)")
    int deactivateAllOfUser(@Param("userId") String userId, @Param("keepSessionId") String keepSessionId);
}
