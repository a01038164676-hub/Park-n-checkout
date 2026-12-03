package com.pnc.payment.discount;

/**
 * [전략 패턴] 할인 정책 인터페이스.
 * 새 할인을 추가할 때는 이 인터페이스를 구현한 @Component 클래스만 추가하면
 * DiscountCalculator 가 런타임에 자동으로 수집·적용합니다 (기존 코드 수정 불필요 - OCP).
 */
public interface DiscountPolicy {

    /** 정책 코드 (예: COMPACT_CAR) */
    String code();

    /** 화면 표시용 이름 */
    String displayName();

    /**
     * 같은 그룹 안에서는 할인율이 가장 큰 정책 하나만 적용되고,
     * 서로 다른 그룹끼리는 중복(곱셈) 적용됩니다.
     */
    DiscountGroup group();

    boolean isApplicable(DiscountContext ctx);

    /** 할인율(%) 0~100 */
    int rate(DiscountContext ctx);

    enum DiscountGroup {
        /** 차종 할인 (경차, 친환경차 등) - 서로 중복 불가 */
        VEHICLE,
        /** 요일 할인 */
        DAY,
        /** 이용 시간 할인 */
        DURATION
    }
}
