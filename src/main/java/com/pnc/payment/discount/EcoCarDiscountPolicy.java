package com.pnc.payment.discount;

import org.springframework.stereotype.Component;

import com.pnc.common.CarType;

/** 전기·친환경차 할인: 공영주차장 50%, 민영 10% */
@Component
public class EcoCarDiscountPolicy implements DiscountPolicy {

    @Override
    public String code() { return "ECO_CAR"; }

    @Override
    public String displayName() { return "친환경차 할인"; }

    @Override
    public DiscountGroup group() { return DiscountGroup.VEHICLE; }

    @Override
    public boolean isApplicable(DiscountContext ctx) {
        return ctx.carType() == CarType.EV;
    }

    @Override
    public int rate(DiscountContext ctx) {
        return ctx.publicLot() ? 50 : 10;
    }
}
