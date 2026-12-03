package com.pnc.auth;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface GuestRepository extends JpaRepository<Guest, Long> {

    Optional<Guest> findFirstByPhoneOrderByGuestIdDesc(String phone);

    /** 예약 생성 시 같은 비회원의 요청을 한 줄로 세우기 위한 행 잠금 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "10000")})
    @Query("select g from Guest g where g.guestId = :guestId")
    Optional<Guest> findByIdForUpdate(@Param("guestId") Long guestId);
}
