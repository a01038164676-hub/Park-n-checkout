package com.pnc.parking;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 날짜별 요금 산출: PARKING_FEE 에 해당 날짜 행이 있으면 그 값을, 없으면 주차장 기본 요금을 사용합니다.
 */
@Component
public class FeeCalculator {

    private final ParkingFeeRepository feeRepository;

    public FeeCalculator(ParkingFeeRepository feeRepository) {
        this.feeRepository = feeRepository;
    }

    public record FeeInfo(LocalDate applyDate, int hourlyFee, int dailyFee, boolean specialRate) {
    }

    @Transactional(readOnly = true)
    public FeeInfo feeFor(ParkingLot lot, LocalDate date) {
        if (lot.isFree()) {
            return new FeeInfo(date, 0, 0, false);
        }
        return feeRepository.findByLotAndDate(lot.getLotId(), date)
                .map(f -> new FeeInfo(date, f.getHourlyFee(), f.getDailyFee(), true))
                .orElseGet(() -> new FeeInfo(date, lot.getBaseHourlyFee(), lot.getBaseDailyFee(), false));
    }

    /** 여러 주차장의 같은 날짜 요금을 한 번의 쿼리로 조회 (지도 마커용, N+1 방지) */
    @Transactional(readOnly = true)
    public Map<Long, FeeInfo> feesFor(List<ParkingLot> lots, LocalDate date) {
        Map<Long, FeeInfo> result = new HashMap<>();
        if (lots.isEmpty()) return result;
        List<Long> ids = lots.stream().map(ParkingLot::getLotId).toList();
        Map<Long, ParkingFee> special = new HashMap<>();
        for (ParkingFee f : feeRepository.findByLotIdsAndDate(ids, date)) {
            special.put(f.getLot().getLotId(), f);
        }
        for (ParkingLot lot : lots) {
            ParkingFee f = special.get(lot.getLotId());
            if (lot.isFree()) {
                result.put(lot.getLotId(), new FeeInfo(date, 0, 0, false));
            } else if (f != null) {
                result.put(lot.getLotId(), new FeeInfo(date, f.getHourlyFee(), f.getDailyFee(), true));
            } else {
                result.put(lot.getLotId(), new FeeInfo(date, lot.getBaseHourlyFee(), lot.getBaseDailyFee(), false));
            }
        }
        return result;
    }

    /** 이용 시간에 대한 기본 요금 (종일권이 더 싸면 종일 요금 적용) */
    public static int baseAmount(FeeInfo fee, int hours) {
        long amount = (long) fee.hourlyFee() * hours;
        if (fee.dailyFee() > 0 && amount > fee.dailyFee()) {
            amount = fee.dailyFee();
        }
        return (int) Math.min(amount, Integer.MAX_VALUE);
    }
}
