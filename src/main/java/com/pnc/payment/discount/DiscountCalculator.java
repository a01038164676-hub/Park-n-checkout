package com.pnc.payment.discount;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.pnc.config.PncProperties;

/**
 * [전략 패턴 - Context] 등록된 모든 DiscountPolicy 를 런타임에 평가해 최대 할인을 자동 산출합니다.
 * 1) 같은 그룹 내에서는 가장 큰 할인 1개
 * 2) 그룹 간에는 곱셈 방식으로 중복 적용 : 1 - (1-a)(1-b)...
 * 3) 전체 할인율 상한(pnc.discount.max-rate) 적용, 10원 단위 절사
 */
@Component
public class DiscountCalculator {

    private final List<DiscountPolicy> policies;
    private final int maxRate;

    public DiscountCalculator(List<DiscountPolicy> policies, PncProperties props) {
        this.policies = policies;
        this.maxRate = Math.max(0, Math.min(100, props.getDiscount().getMaxRate()));
    }

    public record AppliedDiscount(String code, String name, int rate) {
    }

    public record DiscountResult(int baseAmount, int discountAmount, int finalAmount,
                                 double effectiveRate, List<AppliedDiscount> applied) {

        /** DB 저장용 요약 문자열 (예: "경차 할인 50%, 주말 할인 10%") */
        public String summary() {
            if (applied.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (AppliedDiscount a : applied) {
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(a.name()).append(' ').append(a.rate()).append('%');
            }
            return sb.toString();
        }
    }

    public DiscountResult calculate(DiscountContext ctx) {
        Map<DiscountPolicy.DiscountGroup, AppliedDiscount> bestPerGroup = new EnumMap<>(DiscountPolicy.DiscountGroup.class);
        for (DiscountPolicy policy : policies) {
            if (!policy.isApplicable(ctx)) continue;
            int rate = Math.max(0, Math.min(100, policy.rate(ctx)));
            if (rate == 0) continue;
            AppliedDiscount current = bestPerGroup.get(policy.group());
            if (current == null || rate > current.rate()) {
                bestPerGroup.put(policy.group(), new AppliedDiscount(policy.code(), policy.displayName(), rate));
            }
        }
        List<AppliedDiscount> applied = new ArrayList<>(bestPerGroup.values());
        applied.sort(Comparator.comparingInt(AppliedDiscount::rate).reversed());

        double remain = 1.0;
        for (AppliedDiscount a : applied) {
            remain *= (1.0 - a.rate() / 100.0);
        }
        double effectiveRate = Math.min(maxRate, (1.0 - remain) * 100.0);
        effectiveRate = Math.round(effectiveRate * 100.0) / 100.0;

        int discount = applyRateDiscount(ctx.baseAmount(), effectiveRate);
        return new DiscountResult(ctx.baseAmount(), discount, ctx.baseAmount() - discount, effectiveRate, applied);
    }

    /** 금액에 할인율을 적용했을 때의 할인액 (10원 단위 절사) */
    public static int applyRateDiscount(int amount, double ratePercent) {
        if (amount <= 0 || ratePercent <= 0) return 0;
        int discount = (int) Math.floor(amount * ratePercent / 100.0);
        return (discount / 10) * 10;
    }
}
