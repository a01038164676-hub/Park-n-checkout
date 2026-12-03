package com.pnc.reservation;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    /** 같은 주차장·같은 날짜에 자리를 점유하고 있는 예약 */
    @Query("select r from Reservation r where r.lot.lotId = :lotId and r.visitDate = :date and r.status in :statuses")
    List<Reservation> findByLotDateAndStatuses(@Param("lotId") Long lotId,
                                               @Param("date") LocalDate date,
                                               @Param("statuses") Collection<ReservationStatus> statuses);

    /**
     * 같은 차량(공백 무시)이 같은 날 시간이 겹치게 잡아 둔 예약 (주차장 상관없이)
     * 겹침: 기존 시작 < 새 종료  그리고  기존 종료 > 새 시작
     */
    @Query("select r from Reservation r join fetch r.lot where r.visitDate = :date and r.status in :statuses"
            + " and replace(r.carNumber, ' ', '') = :carNumber"
            + " and r.startHour < :endHour and r.startHour + r.usageHours > :startHour")
    List<Reservation> findOverlappingByCar(@Param("carNumber") String carNumber,
                                           @Param("date") LocalDate date,
                                           @Param("startHour") int startHour,
                                           @Param("endHour") int endHour,
                                           @Param("statuses") Collection<ReservationStatus> statuses);

    /** 주어진 주차장 중 예약이 한 건이라도 있는 주차장 번호 */
    @Query("select distinct r.lot.lotId from Reservation r where r.lot.lotId in :lotIds")
    List<Long> findLotIdsWithReservations(@Param("lotIds") Collection<Long> lotIds);

    /** 이 결제수단으로 잡힌 예약이 있는지 (있으면 출차 자동결제에 필요하므로 행을 지우지 않음) */
    boolean existsByMethodId(Long methodId);

    @Query("select r from Reservation r join fetch r.lot where r.userId = :userId order by r.reservationId desc")
    List<Reservation> findAllByUserId(@Param("userId") String userId);

    @Query("select r from Reservation r join fetch r.lot where r.guestId = :guestId order by r.reservationId desc")
    List<Reservation> findAllByGuestId(@Param("guestId") Long guestId);
}
