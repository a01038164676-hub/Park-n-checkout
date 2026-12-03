package com.pnc.payment;

/**
 * 초과 요금 계산 (출차 정산)
 *
 * 기준은 주차장마다 다릅니다. 전국주차장정보표준데이터의 "추가단위시간 / 추가단위요금"
 * (예: 공영 노외 5분 200원, 상업시설 부설 10분 1,000원)을 그대로 씁니다.
 * - 예약 종료 후 유예 시간(기본 10분) 이내 출차: 0원
 * - 유예 시간을 넘기면 예약 종료 시각부터 센 초과 시간을 추가단위시간으로 올림 x 추가단위요금
 * - 공공데이터에 추가요금 정보가 없는 주차장만 대체 기준을 씀:
 *   pnc.reservation.overtime-unit-fee 가 0 이하(기본)면 그 주차장 1시간 요금에 비례 (5분 단위, 10원 반올림)
 * - 무료 주차장은 0원
 */
public final class OvertimeFee {

    private OvertimeFee() {
    }

    /**
     * @param unitMinutes 추가단위시간(분)
     * @param unitFee     추가단위요금(원)
     * @param fromPublicData true: 공공데이터 값, false: 정보가 없어 대체 기준으로 계산한 값
     */
    public record Rule(int unitMinutes, int unitFee, boolean fromPublicData) {
    }

    public record Result(int units, Rule rule, int fee) {
    }

    /** 주차장의 초과 요금 기준 (공공데이터 우선, 없으면 대체 기준) */
    public static Rule ruleFor(Integer lotUnitMinutes, Integer lotUnitFee, int hourlyFee,
                               int fallbackUnitMinutes, int fallbackUnitFee) {
        if (lotUnitMinutes != null && lotUnitMinutes > 0 && lotUnitFee != null && lotUnitFee > 0) {
            return new Rule(lotUnitMinutes, lotUnitFee, true);
        }
        int unitMin = Math.max(1, fallbackUnitMinutes);
        int fee = fallbackUnitFee > 0
                ? fallbackUnitFee
                : (int) (Math.round(Math.max(0, hourlyFee) * unitMin / 60.0 / 10.0) * 10);
        return new Rule(unitMin, fee, false);
    }

    public static Result calculate(long overtimeMinutes, long graceMinutes, Rule rule, boolean freeLot) {
        if (freeLot || rule == null || rule.unitFee() <= 0 || overtimeMinutes <= 0 || overtimeMinutes <= graceMinutes) {
            return new Result(0, rule, 0);
        }
        int unitMin = Math.max(1, rule.unitMinutes());
        int units = (int) ((overtimeMinutes + unitMin - 1) / unitMin);
        return new Result(units, rule, units * rule.unitFee());
    }
}
