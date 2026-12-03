package com.pnc.payment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 초과 요금: 주차장별 공공데이터(추가단위시간/요금) 우선, 없으면 1시간 요금 비례 */
class OvertimeFeeTest {

    private static final long GRACE = 10;

    @Test
    void usesPublicDataRuleOfEachLot() {
        // 공영 노외: 5분마다 200원
        OvertimeFee.Rule publicLot = OvertimeFee.ruleFor(5, 200, 2400, 5, 0);
        assertThat(publicLot.fromPublicData()).isTrue();
        assertThat(OvertimeFee.calculate(90, GRACE, publicLot, false).fee()).isEqualTo(18 * 200);

        // 상업시설 부설: 10분마다 1,000원
        OvertimeFee.Rule mall = OvertimeFee.ruleFor(10, 1000, 4800, 5, 0);
        assertThat(OvertimeFee.calculate(13, GRACE, mall, false).fee()).isEqualTo(2 * 1000);
        assertThat(OvertimeFee.calculate(40, GRACE, mall, false).fee()).isEqualTo(4 * 1000);
    }

    @Test
    void graceAndFreeLotAreZero() {
        OvertimeFee.Rule r = OvertimeFee.ruleFor(5, 200, 2400, 5, 0);
        assertThat(OvertimeFee.calculate(10, GRACE, r, false).fee()).isZero();
        assertThat(OvertimeFee.calculate(0, GRACE, r, false).fee()).isZero();
        assertThat(OvertimeFee.calculate(120, GRACE, r, true).fee()).isZero();
    }

    @Test
    void fallsBackToHourlyFeeWhenNoPublicData() {
        // 정보 없음 + 대체 기준 비례(0): 시간당 3,000원 -> 5분당 250원
        OvertimeFee.Rule est = OvertimeFee.ruleFor(null, null, 3000, 5, 0);
        assertThat(est.fromPublicData()).isFalse();
        assertThat(est.unitFee()).isEqualTo(250);
        assertThat(OvertimeFee.calculate(130, GRACE, est, false).fee()).isEqualTo(26 * 250);

        // 대체 기준을 고정 금액으로 둔 경우: 5분당 500원
        OvertimeFee.Rule fixed = OvertimeFee.ruleFor(0, 0, 3000, 5, 500);
        assertThat(OvertimeFee.calculate(13, GRACE, fixed, false).fee()).isEqualTo(3 * 500);
    }
}
