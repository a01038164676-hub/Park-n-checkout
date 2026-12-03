package com.pnc.parking;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ParkingFeeRepository extends JpaRepository<ParkingFee, Long> {

    @Modifying
    @Query("delete from ParkingFee f where f.lot.lotId in :lotIds")
    int deleteByLotIds(@Param("lotIds") List<Long> lotIds);

    @Query("select f from ParkingFee f where f.lot.lotId = :lotId and f.applyDate = :date")
    Optional<ParkingFee> findByLotAndDate(@Param("lotId") Long lotId, @Param("date") LocalDate date);

    @Query("select f from ParkingFee f where f.lot.lotId in :lotIds and f.applyDate = :date")
    List<ParkingFee> findByLotIdsAndDate(@Param("lotIds") List<Long> lotIds, @Param("date") LocalDate date);

    @Query("select f from ParkingFee f where f.lot.lotId = :lotId and f.applyDate between :from and :to order by f.applyDate")
    List<ParkingFee> findByLotAndRange(@Param("lotId") Long lotId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
