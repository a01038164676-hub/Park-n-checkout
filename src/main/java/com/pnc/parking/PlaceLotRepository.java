package com.pnc.parking;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlaceLotRepository extends JpaRepository<PlaceLot, PlaceLot.PlaceLotId> {

    /** 장소 -> 연관주차장 -> 주차장 (거리순) */
    @Query("select pl from PlaceLot pl join fetch pl.lot where pl.place.placeId = :placeId order by pl.distanceM asc")
    List<PlaceLot> findByPlaceOrderByDistance(@Param("placeId") Long placeId);

    @Modifying
    @Query("delete from PlaceLot pl where pl.id.placeId = :placeId")
    int deleteByPlaceId(@Param("placeId") Long placeId);

    @Modifying
    @Query("delete from PlaceLot pl where pl.id.lotId in :lotIds")
    int deleteByLotIds(@Param("lotIds") java.util.List<Long> lotIds);
}
