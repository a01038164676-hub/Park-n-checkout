package com.pnc.payment.discount;

import org.springframework.stereotype.Component;

/** 장시간 예약 할인: 4시간 이상 5%, 8시간 이상 10% (출퇴근 운전자 대상) */
@Component
public class LongStayDiscountPolicy implements DiscountPolicy {

    @Override
    public String code() { return "LONG_STAY"; }

    @Override
    public String displayName() { return "장시간 예약 할인"; }

    @Override
    public DiscountGroup group() { return DiscountGroup.DURATION; }

    @Override
    public boolean isApplicable(DiscountContext ctx) {
        return ctx.usageHours() >= 4;
    }

    @Override
    public int rate(DiscountContext ctx) {
        return ctx.usageHours() >= 8 ? 10 : 5;
    }
}
