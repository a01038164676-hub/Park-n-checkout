package com.pnc.reservation;

public enum ReservationStatus {
    /** 자리는 선점했고 선불 결제 진행 중 */
    PENDING_PAYMENT,
    /** 예약 확정 */
    CONFIRMED,
    /** 선불 결제 실패 (자리 해제됨) */
    PAYMENT_FAILED,
    /** 출차 정산 완료 */
    CHECKED_OUT,
    /** 예약 취소 */
    CANCELLED
}
