package com.pnc.payment.discount;

import org.springframework.stereotype.Component;

import com.pnc.common.CarType;

/** 경차 할인: 공영주차장 50% (주차장법 시행령 감면 기준), 민영 20% */
@Component
public class CompactCarDiscountPolicy implements DiscountPolicy {

    @Override
    public String code() { return "COMPACT_CAR"; }

    @Override
    public String displayName() { return "경차 할인"; }

    @Override
    public DiscountGroup group() { return DiscountGroup.VEHICLE; }

    @Override
    public boolean isApplicable(DiscountContext ctx) {
        return ctx.carType() == CarType.COMPACT;
    }

    @Override
    public int rate(DiscountContext ctx) {
        return ctx.publicLot() ? 50 : 20;
    }
}
