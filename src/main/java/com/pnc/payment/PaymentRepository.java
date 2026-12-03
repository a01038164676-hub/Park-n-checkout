package com.pnc.payment;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    /** 이 결제수단으로 결제한 기록이 있는지 (결제 내역이 가리키므로 행을 지우지 않음) */
    boolean existsByMethod_MethodId(Long methodId);

    @Query("select p from Payment p where p.reservation.reservationId = :reservationId order by p.payId asc")
    List<Payment> findByReservationId(@Param("reservationId") Long reservationId);
}
