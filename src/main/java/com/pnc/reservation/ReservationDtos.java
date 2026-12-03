package com.pnc.reservation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.pnc.payment.PaymentDtos.PaymentDto;
import com.pnc.payment.discount.DiscountCalculator.AppliedDiscount;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ReservationDtos {

    private ReservationDtos() {
    }

    /**
     * 주차면 예약 요청
     * payTiming: PREPAY(선불 - 등록 카드로 즉시 결제) / POSTPAY(후불 - 출차 시 정산)
     * payMethod: CARD(등록 카드) / ONSITE(현장 결제, 후불만)
     * carNumber/carType 생략 시 회원(비회원)에 등록된 차량 정보 사용
     */
    public record CreateRequest(
            @NotNull(message = "lotId 필수") Long lotId,
            @NotNull(message = "방문 날짜 필수") LocalDate visitDate,
            @NotNull(message = "시작 시각 필수") @Min(0) @Max(23) Integer startHour,
            @NotNull(message = "이용 시간 필수") @Min(1) @Max(24) Integer usageHours,
            @Size(max = 15) String carNumber,
            String carType,
            @NotBlank @Pattern(regexp = "PREPAY|POSTPAY", message = "PREPAY 또는 POSTPAY") String payTiming,
            @Pattern(regexp = "CARD|ONSITE", message = "CARD 또는 ONSITE") String payMethod,
            Long methodId) {
    }

    public record QuoteResponse(
            Long lotId,
            LocalDate visitDate,
            int usageHours,
            String carType,
            int hourlyFee,
            int dailyFee,
            int baseFee,
            int discountAmount,
            double discountRate,
            int totalFee,
            List<AppliedDiscount> appliedDiscounts) {
    }

    public record ReservationResponse(
            Long reservationId,
            Long lotId,
            String lotName,
            String lotAddress,
            LocalDate visitDate,
            int startHour,
            int usageHours,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String carNumber,
            String carType,
            String payTiming,
            String payMethod,
            Long methodId,
            int baseFee,
            int discountAmount,
            double discountRate,
            String discountDetail,
            int totalFee,
            String status,
            int overtimeMinutes,
            int overtimeFee,
            LocalDateTime checkoutAt,
            LocalDateTime createdAt,
            boolean cancellable,
            /** true: 과거예약조회 대상 (출차 완료 또는 이용 종료 후 6시간 경과) */
            boolean past,
            List<PaymentDto> payments) {
    }

    /** 과거예약조회에서 선택 삭제 */
    public record HistoryDeleteRequest(
            @jakarta.validation.constraints.NotEmpty(message = "삭제할 예약을 선택하세요") List<Long> reservationIds) {
    }

    public record HistoryDeleteResponse(int deleted) {
    }

    public record CancelResponse(Long reservationId, String status, int refundedAmount, String message) {
    }
}
