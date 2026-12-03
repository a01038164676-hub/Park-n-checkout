package com.pnc.payment;

import java.time.LocalDateTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    /** 결제창(카드 등록) 호출에 필요한 값 */
    public record CardPrepareResponse(String clientKey, String customerKey, String successUrl, String failUrl,
                                      String customerName, String customerEmail) {
    }

    /** 결제 수단(빌링키) 등록: successUrl 로 받은 authKey, customerKey 전달 */
    public record CardRegisterRequest(@NotBlank String authKey, @NotBlank String customerKey) {
    }

    public record PaymentMethodDto(Long methodId, String cardCompany, String cardNumber, LocalDateTime createdAt) {

        public static PaymentMethodDto from(PaymentMethod m) {
            return new PaymentMethodDto(m.getMethodId(), m.getCardCompany(), m.getCardNumber(), m.getCreatedAt());
        }
    }

    public record PaymentDto(Long payId, Long methodId, String payType, String payCategory, int amount,
                             String status, String errorReason, String orderId, LocalDateTime paidAt) {

        public static PaymentDto from(Payment p, Long methodId) {
            return new PaymentDto(p.getPayId(), methodId, p.getPayType(), p.getPayCategory(), p.getAmount(),
                    p.getStatus(), p.getErrorReason(), p.getOrderId(), p.getPaidAt());
        }
    }

    /**
     * 출차 및 자동 후불 정산 (Express Pay)
     * exitTime 을 비우면 현재 시각으로 출차 처리합니다 (Postman 테스트 시 원하는 출차 시각 지정 가능)
     */
    public record CheckoutRequest(@NotNull Long reservationId, LocalDateTime exitTime) {
    }

    public record CheckoutResponse(
            Long reservationId,
            boolean success,
            String reservationStatus,
            LocalDateTime reservedEnd,
            LocalDateTime exitTime,
            int overtimeMinutes,
            int overtimeHours,
            int overtimeFee,
            int chargedAmount,
            int onsiteAmount,
            String payTiming,
            String payMethod,
            PaymentDto payment,
            String message) {
    }
}
