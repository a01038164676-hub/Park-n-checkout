package com.pnc.payment.discount;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.pnc.common.CarType;
import com.pnc.config.PncProperties;

class DiscountCalculatorTest {

    private final DiscountCalculator calculator = new DiscountCalculator(
            List.of(new CompactCarDiscountPolicy(), new EcoCarDiscountPolicy(),
                    new WeekendDiscountPolicy(), new LongStayDiscountPolicy()),
            new PncProperties());

    private static final LocalDate SATURDAY = LocalDate.of(2026, 11, 2).with(TemporalAdjusters.next(java.time.DayOfWeek.SATURDAY));
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 2).with(TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));

    @Test
    void compactCarAtPublicLotOnWeekendStacksAcrossGroups() {
        // 경차 50% x 주말 10% -> 1 - 0.5*0.9 = 55%
        DiscountCalculator.DiscountResult r = calculator.calculate(
                new DiscountContext(CarType.COMPACT, true, SATURDAY, 2, 6000));
        assertThat(r.effectiveRate()).isEqualTo(55.0);
        assertThat(r.discountAmount()).isEqualTo(3300);
        assertThat(r.finalAmount()).isEqualTo(2700);
        assertThat(r.applied()).hasSize(2);
    }

    @Test
    void noDiscountForGeneralCarOnWeekdayShortStay() {
        DiscountCalculator.DiscountResult r = calculator.calculate(
                new DiscountContext(CarType.GENERAL, false, MONDAY, 2, 6000));
        assertThat(r.discountAmount()).isZero();
        assertThat(r.applied()).isEmpty();
    }

    @Test
    void cappedAtMaxRate() {
        // 친환경 50% x 주말 10% x 8시간 10% = 59.5% (상한 70% 이내)
        DiscountCalculator.DiscountResult r = calculator.calculate(
                new DiscountContext(CarType.EV, true, SATURDAY, 8, 10000));
        assertThat(r.effectiveRate()).isEqualTo(59.5);
        assertThat(r.finalAmount()).isEqualTo(10000 - 5950);
    }
}
