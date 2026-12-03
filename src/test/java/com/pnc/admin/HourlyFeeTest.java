package com.pnc.admin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 표준데이터 요금 체계 -> 1시간 요금 환산 */
class HourlyFeeTest {

    @Test
    void basicThirtyMinutesPlusTenMinuteUnits() {
        // 기본 30분 1,000원 + 10분당 500원 -> 1,000 + 3 * 500 = 2,500원
        assertThat(ParkingDataSyncService.hourlyFee(30, 1000, 10, 500)).isEqualTo(2500);
    }

    @Test
    void basicSixtyMinutes() {
        assertThat(ParkingDataSyncService.hourlyFee(60, 3000, 30, 1500)).isEqualTo(3000);
    }

    @Test
    void onlyUnitCharge() {
        assertThat(ParkingDataSyncService.hourlyFee(0, 0, 5, 250)).isEqualTo(3000);
    }
}
