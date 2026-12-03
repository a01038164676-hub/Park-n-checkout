package com.pnc.payment.discount;

import java.time.LocalDate;

import com.pnc.common.CarType;

/**
 * 할인 판단에 필요한 정보.
 *
 * @param carType    차종
 * @param publicLot  공영주차장 여부
 * @param visitDate  방문일
 * @param usageHours 이용 시간
 * @param baseAmount 할인 전 금액
 */
public record DiscountContext(CarType carType, boolean publicLot, LocalDate visitDate, int usageHours, int baseAmount) {
}
