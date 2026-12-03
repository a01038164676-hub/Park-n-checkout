package com.pnc.reservation;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.ApiResponse;
import com.pnc.common.ErrorCode;
import com.pnc.reservation.ReservationDtos.CancelResponse;
import com.pnc.reservation.ReservationDtos.HistoryDeleteRequest;
import com.pnc.reservation.ReservationDtos.HistoryDeleteResponse;
import com.pnc.reservation.ReservationDtos.CreateRequest;
import com.pnc.reservation.ReservationDtos.QuoteResponse;
import com.pnc.reservation.ReservationDtos.ReservationResponse;

import jakarta.validation.Valid;

/** 담당: 김상윤 - 예약 */
@RestController
@RequestMapping("/reservation")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    /** DB 락 기반 주차면 예약 (선불 결제 포함) */
    @PostMapping
    public ResponseEntity<ApiResponse<ReservationResponse>> create(@AuthenticationPrincipal AuthPrincipal p,
                                                                   @Valid @RequestBody CreateRequest req) {
        ReservationService.CreateResult result = reservationService.create(p, req);
        if (!result.success()) {
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
                    .body(ApiResponse.fail(ErrorCode.PAYMENT_FAILED.name(), result.message(), result.reservation()));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(result.message(), result.reservation()));
    }

    /** 예약 요금 미리보기 (할인 자동 적용 결과) */
    @GetMapping("/quote")
    public ApiResponse<QuoteResponse> quote(@AuthenticationPrincipal AuthPrincipal p,
                                            @RequestParam Long lotId,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate visitDate,
                                            @RequestParam int usageHours,
                                            @RequestParam(required = false) String carType) {
        return ApiResponse.ok(reservationService.quote(p, lotId, visitDate, usageHours, carType));
    }

    /** 내 예약 목록 */
    /**
     * 내 예약 목록
     * scope=current : 나의 예약 화면 (진행 중·예정, 출차 전이고 이용 종료 후 6시간 이내)
     * scope=past    : 과거예약조회 (출차 완료 또는 이용 종료 후 6시간 경과)
     * 생략          : 전체
     */
    @GetMapping("/my")
    public ApiResponse<List<ReservationResponse>> my(@AuthenticationPrincipal AuthPrincipal p,
                                                     @RequestParam(value = "scope", required = false) String scope) {
        return ApiResponse.ok(reservationService.list(p, scope));
    }

    /** 과거예약조회 - 선택한 예약 기록 삭제 */
    @PostMapping("/history/delete")
    public ApiResponse<HistoryDeleteResponse> deleteHistory(@AuthenticationPrincipal AuthPrincipal p,
                                                            @Valid @RequestBody HistoryDeleteRequest req) {
        int n = reservationService.deleteHistory(p, req.reservationIds());
        return ApiResponse.ok(n + "건의 예약 기록을 삭제했습니다.", new HistoryDeleteResponse(n));
    }

    /** 예약 내역 및 상태 조회 */
    @GetMapping("/{reservationId}")
    public ApiResponse<ReservationResponse> get(@AuthenticationPrincipal AuthPrincipal p, @PathVariable Long reservationId) {
        return ApiResponse.ok(reservationService.get(p, reservationId));
    }

    /** 주차 예약 취소 및 환불 (토스페이먼츠 결제 취소) */
    @PutMapping("/{reservationId}/cancel")
    public ApiResponse<CancelResponse> cancel(@AuthenticationPrincipal AuthPrincipal p, @PathVariable Long reservationId) {
        CancelResponse res = reservationService.cancel(p, reservationId);
        return ApiResponse.ok(res.message(), res);
    }
}
