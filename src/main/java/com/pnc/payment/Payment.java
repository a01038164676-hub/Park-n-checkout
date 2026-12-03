package com.pnc.payment;

import java.time.LocalDateTime;

import com.pnc.reservation.Reservation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 결제 (ERD: PAYMENT) - 예약 1건당 여러 번 결제 시도, 수단·금액·상태·오류 원인 기록
 */
@Entity
@Table(name = "payment")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "pay_id")
    private Long payId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false)
    private Reservation reservation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "method_id")
    private PaymentMethod method;

    /** CARD(등록카드) / ONSITE(현장) */
    @Column(name = "pay_type", length = 10, nullable = false)
    private String payType;

    /** PREPAY(선불) / POSTPAY(후불 정산) / OVERTIME(초과요금) */
    @Column(name = "pay_category", length = 10, nullable = false)
    private String payCategory;

    @Column(name = "amount", nullable = false)
    private int amount;

    /** READY / DONE / FAILED / CANCELED / ONSITE_PENDING */
    @Column(name = "status", length = 20, nullable = false)
    private String status;

    @Column(name = "error_reason", length = 200)
    private String errorReason;

    @Column(name = "order_id", length = 64)
    private String orderId;

    @Column(name = "payment_key", length = 200)
    private String paymentKey;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected Payment() {
    }

    public Payment(Reservation reservation, PaymentMethod method, String payType, String payCategory,
                   int amount, String orderId) {
        this.reservation = reservation;
        this.method = method;
        this.payType = payType;
        this.payCategory = payCategory;
        this.amount = amount;
        this.orderId = orderId;
        this.status = "READY";
        this.createdAt = LocalDateTime.now();
    }

    public void markDone(String paymentKey) {
        this.status = "DONE";
        this.paymentKey = paymentKey;
        this.paidAt = LocalDateTime.now();
        this.errorReason = null;
    }

    public void markFailed(String reason) {
        this.status = "FAILED";
        this.errorReason = reason == null ? null : (reason.length() > 200 ? reason.substring(0, 200) : reason);
    }

    public void markOnsitePending() {
        this.status = "ONSITE_PENDING";
    }

    public void markCanceled() {
        this.status = "CANCELED";
        this.canceledAt = LocalDateTime.now();
    }

    public Long getPayId() { return payId; }
    public Reservation getReservation() { return reservation; }
    public PaymentMethod getMethod() { return method; }
    public String getPayType() { return payType; }
    public String getPayCategory() { return payCategory; }
    public int getAmount() { return amount; }
    public String getStatus() { return status; }
    public String getErrorReason() { return errorReason; }
    public String getOrderId() { return orderId; }
    public String getPaymentKey() { return paymentKey; }
    public LocalDateTime getPaidAt() { return paidAt; }
    public LocalDateTime getCanceledAt() { return canceledAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
