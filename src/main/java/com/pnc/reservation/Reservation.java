package com.pnc.reservation;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.CarType;
import com.pnc.parking.ParkingLot;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 예약 (ERD: RESERVATION)
 * ERD 컬럼 + 시작 시각(start_hour), 결제수단, 할인/초과요금/출차 정보
 */
@Entity
@Table(name = "reservation", indexes = {
        @Index(name = "idx_resv_lot_date", columnList = "lot_id, visit_date"),
        @Index(name = "idx_resv_user", columnList = "user_id"),
        @Index(name = "idx_resv_guest", columnList = "guest_id")
})
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "reservation_id")
    private Long reservationId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lot_id", nullable = false)
    private ParkingLot lot;

    @Column(name = "user_id", length = 20)
    private String userId;

    @Column(name = "guest_id")
    private Long guestId;

    @Column(name = "visit_date", nullable = false)
    private LocalDate visitDate;

    /** 이용 시작 시각 (0~23시, 1시간 단위) */
    @Column(name = "start_hour", nullable = false)
    private int startHour;

    @Column(name = "usage_hours", nullable = false)
    private int usageHours;

    @Column(name = "car_number", length = 15, nullable = false)
    private String carNumber;

    @JdbcTypeCode(SqlTypes.VARCHAR)   // DB 의 ENUM 타입 대신 VARCHAR 로 저장 (차종 추가 시 스키마 변경 불필요)
    @Enumerated(EnumType.STRING)
    @Column(name = "car_type", length = 10, nullable = false)
    private CarType carType;

    /** PREPAY(선불) / POSTPAY(후불) */
    @Column(name = "pay_timing", length = 10, nullable = false)
    private String payTiming;

    /** CARD(등록카드) / ONSITE(현장결제) */
    @Column(name = "pay_method", length = 10, nullable = false)
    private String payMethod;

    /** 사용할 결제수단 (PAYMENT_METHOD.method_id) */
    @Column(name = "method_id")
    private Long methodId;

    @Column(name = "base_fee", nullable = false)
    private int baseFee;

    @Column(name = "discount_amount", nullable = false)
    private int discountAmount;

    @Column(name = "discount_rate", nullable = false)
    private double discountRate;

    @Column(name = "discount_detail", length = 300)
    private String discountDetail;

    /** 예상 요금 (할인 후) */
    @Column(name = "total_fee", nullable = false)
    private int totalFee;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private ReservationStatus status;

    @Column(name = "overtime_minutes", nullable = false)
    private int overtimeMinutes;

    @Column(name = "overtime_fee", nullable = false)
    private int overtimeFee;

    @Column(name = "checkout_at")
    private LocalDateTime checkoutAt;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 과거예약조회에서 사용자가 삭제한 시각 (결제 기록 보존을 위해 실제 행은 지우지 않고 숨김) */
    @Column(name = "hidden_at")
    private LocalDateTime hiddenAt;

    protected Reservation() {
    }

    public Reservation(ParkingLot lot, AuthPrincipal owner, LocalDate visitDate, int startHour, int usageHours,
                       String carNumber, CarType carType, String payTiming, String payMethod, Long methodId,
                       int baseFee, int discountAmount, double discountRate, String discountDetail, int totalFee,
                       ReservationStatus status) {
        this.lot = lot;
        this.userId = owner.userId();
        this.guestId = owner.guestId();
        this.visitDate = visitDate;
        this.startHour = startHour;
        this.usageHours = usageHours;
        this.carNumber = carNumber;
        this.carType = carType;
        this.payTiming = payTiming;
        this.payMethod = payMethod;
        this.methodId = methodId;
        this.baseFee = baseFee;
        this.discountAmount = discountAmount;
        this.discountRate = discountRate;
        this.discountDetail = discountDetail;
        this.totalFee = totalFee;
        this.status = status;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isOwnedBy(AuthPrincipal p) {
        if (p == null) return false;
        if (p.isUser()) return p.userId().equals(userId);
        return guestId != null && guestId.equals(p.guestId());
    }

    public LocalDateTime reservedStart() {
        return visitDate.atTime(startHour, 0);
    }

    public boolean isHidden() {
        return hiddenAt != null;
    }

    public void hideFromHistory(LocalDateTime now) {
        if (hiddenAt == null) hiddenAt = now;
    }

    /**
     * 과거 예약: 끝난 예약(출차 완료 / 취소 / 선불 결제 실패)이거나, 이용 종료 시각에서 afterHours 시간이 지난 예약.
     * 취소한 예약은 이용 날짜가 아직 오지 않았어도 바로 과거예약조회로 이동합니다.
     */
    public boolean isPast(LocalDateTime now, long afterHours) {
        return isFinished() || now.isAfter(reservedEnd().plusHours(afterHours));
    }

    /** 더 이상 진행될 일이 없는 예약 (출차 완료 / 취소 / 선불 결제 실패) */
    public boolean isFinished() {
        return status == ReservationStatus.CHECKED_OUT
                || status == ReservationStatus.CANCELLED
                || status == ReservationStatus.PAYMENT_FAILED;
    }

    /** 과거예약조회 정렬 기준 시각: 취소한 예약은 취소 시각, 출차한 예약은 출차 시각, 그 밖에는 이용 종료 시각 */
    public LocalDateTime historyTime() {
        if (status == ReservationStatus.CANCELLED && cancelledAt != null) return cancelledAt;
        if (status == ReservationStatus.CHECKED_OUT && checkoutAt != null) return checkoutAt;
        return reservedEnd();
    }

    public LocalDateTime reservedEnd() {
        return reservedStart().plusHours(usageHours);
    }

    /** 이 예약이 [hour, hour+1) 시간대를 점유하는지 */
    public boolean occupiesHour(int hour) {
        return hour >= startHour && hour < startHour + usageHours;
    }

    public void confirm() {
        this.status = ReservationStatus.CONFIRMED;
    }

    public void markPaymentFailed() {
        this.status = ReservationStatus.PAYMENT_FAILED;
    }

    public void cancel() {
        this.status = ReservationStatus.CANCELLED;
        this.cancelledAt = LocalDateTime.now();
    }

    public void checkout(LocalDateTime exitTime, int overtimeMinutes, int overtimeFee) {
        this.status = ReservationStatus.CHECKED_OUT;
        this.checkoutAt = exitTime;
        this.overtimeMinutes = overtimeMinutes;
        this.overtimeFee = overtimeFee;
    }

    public void useMethod(Long methodId) {
        this.methodId = methodId;
    }

    public Long getReservationId() { return reservationId; }
    public ParkingLot getLot() { return lot; }
    public String getUserId() { return userId; }
    public Long getGuestId() { return guestId; }
    public LocalDate getVisitDate() { return visitDate; }
    public int getStartHour() { return startHour; }
    public int getUsageHours() { return usageHours; }
    public String getCarNumber() { return carNumber; }
    public CarType getCarType() { return carType; }
    public String getPayTiming() { return payTiming; }
    public String getPayMethod() { return payMethod; }
    public Long getMethodId() { return methodId; }
    public int getBaseFee() { return baseFee; }
    public int getDiscountAmount() { return discountAmount; }
    public double getDiscountRate() { return discountRate; }
    public String getDiscountDetail() { return discountDetail; }
    public int getTotalFee() { return totalFee; }
    public ReservationStatus getStatus() { return status; }
    public int getOvertimeMinutes() { return overtimeMinutes; }
    public int getOvertimeFee() { return overtimeFee; }
    public LocalDateTime getCheckoutAt() { return checkoutAt; }
    public LocalDateTime getCancelledAt() { return cancelledAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
