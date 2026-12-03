package com.pnc.payment;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.ApiResponse;
import com.pnc.common.ErrorCode;
import com.pnc.payment.PaymentDtos.CardPrepareResponse;
import com.pnc.payment.PaymentDtos.CardRegisterRequest;
import com.pnc.payment.PaymentDtos.CheckoutRequest;
import com.pnc.payment.PaymentDtos.CheckoutResponse;
import com.pnc.payment.PaymentDtos.PaymentMethodDto;

import jakarta.validation.Valid;

/** 담당: 조우현 - 결제 */
@RestController
@RequestMapping("/payment")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    /** 카드 등록 결제창 호출 전 준비 (clientKey, customerKey, successUrl, failUrl) */
    @GetMapping("/card/prepare")
    public ApiResponse<CardPrepareResponse> prepare(@AuthenticationPrincipal AuthPrincipal p) {
        return ApiResponse.ok(paymentService.prepareCard(p));
    }

    /** 결제 수단(빌링키) 등록 - 토스 결제창 successUrl 로 받은 authKey 로 빌링키 발급 */
    @PostMapping("/card")
    public ApiResponse<PaymentMethodDto> registerCard(@AuthenticationPrincipal AuthPrincipal p,
                                                      @Valid @RequestBody CardRegisterRequest req) {
        return ApiResponse.ok("결제수단이 등록되었습니다.", paymentService.registerCard(p, req.authKey(), req.customerKey()));
    }

    @GetMapping("/card")
    public ApiResponse<List<PaymentMethodDto>> cards(@AuthenticationPrincipal AuthPrincipal p) {
        return ApiResponse.ok(paymentService.listMethods(p));
    }

    @DeleteMapping("/card/{methodId}")
    public ApiResponse<Void> deleteCard(@AuthenticationPrincipal AuthPrincipal p, @PathVariable Long methodId) {
        paymentService.deleteMethod(p, methodId);
        return ApiResponse.ok("결제수단이 삭제되었습니다.", null);
    }

    /** 출차 및 자동 후불 정산 (Express Pay) */
    @PostMapping("/checkout")
    public ResponseEntity<ApiResponse<CheckoutResponse>> checkout(@AuthenticationPrincipal AuthPrincipal p,
                                                                  @Valid @RequestBody CheckoutRequest req) {
        CheckoutResponse res = paymentService.checkout(p, req);
        if (!res.success()) {
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
                    .body(ApiResponse.fail(ErrorCode.PAYMENT_FAILED.name(), res.message(), res));
        }
        return ResponseEntity.ok(ApiResponse.ok(res.message(), res));
    }
}
