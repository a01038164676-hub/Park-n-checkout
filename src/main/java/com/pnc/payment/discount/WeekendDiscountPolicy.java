package com.pnc.payment.discount;

import java.time.DayOfWeek;

import org.springframework.stereotype.Component;

/** 주말(토·일) 할인 10% */
@Component
public class WeekendDiscountPolicy implements DiscountPolicy {

    @Override
    public String code() { return "WEEKEND"; }

    @Override
    public String displayName() { return "주말 할인"; }

    @Override
    public DiscountGroup group() { return DiscountGroup.DAY; }

    @Override
    public boolean isApplicable(DiscountContext ctx) {
        if (ctx.visitDate() == null) return false;
        DayOfWeek d = ctx.visitDate().getDayOfWeek();
        return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
    }

    @Override
    public int rate(DiscountContext ctx) {
        return 10;
    }
}
