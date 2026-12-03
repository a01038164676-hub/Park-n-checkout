package com.pnc.parking;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

public interface ParkingLotRepository extends JpaRepository<ParkingLot, Long> {

    /** 지도 화면 범위(남서~북동) 안의 주차장 - 범위 중심에서 가까운 순 (개수 제한 시 가까운 것부터 남도록) */
    default List<ParkingLot> findInBounds(double swLat, double swLng, double neLat, double neLng, Pageable pageable) {
        return findInBoundsNearCenter(swLat, swLng, neLat, neLng, (swLat + neLat) / 2.0, (swLng + neLng) / 2.0, pageable);
    }

    @Query("select l from ParkingLot l " +
            "where l.latitude between :swLat and :neLat and l.longitude between :swLng and :neLng " +
            "order by abs(l.latitude - :cLat) + abs(l.longitude - :cLng)")
    List<ParkingLot> findInBoundsNearCenter(@Param("swLat") double swLat, @Param("swLng") double swLng,
                                            @Param("neLat") double neLat, @Param("neLng") double neLng,
                                            @Param("cLat") double cLat, @Param("cLng") double cLng,
                                            Pageable pageable);

    List<ParkingLot> findByNameContainingIgnoreCase(String keyword, Pageable pageable);

    List<ParkingLot> findByAddressContainingIgnoreCase(String keyword, Pageable pageable);

    Optional<ParkingLot> findFirstByExternalId(String externalId);

    long countBySource(String source);

    List<ParkingLot> findAllBySource(String source);

    /**
     * [핵심] 예약 시 주차장 행에 비관적 쓰기 락(SELECT ... FOR UPDATE)을 겁니다.
     * 같은 주차장에 대한 동시 예약 요청은 이 지점에서 직렬화되어 오버부킹이 원천 차단됩니다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "10000")})
    @Query("select l from ParkingLot l where l.lotId = :lotId")
    Optional<ParkingLot> findByIdForUpdate(@Param("lotId") Long lotId);
}
