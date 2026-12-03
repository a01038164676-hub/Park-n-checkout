package com.pnc.payment;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.pnc.auth.AuthPrincipal;
import com.pnc.auth.Guest;
import com.pnc.auth.GuestRepository;
import com.pnc.auth.User;
import com.pnc.auth.UserRepository;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;
import com.pnc.parking.FeeCalculator;
import com.pnc.parking.FeeCalculator.FeeInfo;
import com.pnc.payment.PaymentDtos.CardPrepareResponse;
import com.pnc.payment.PaymentDtos.CheckoutRequest;
import com.pnc.payment.PaymentDtos.CheckoutResponse;
import com.pnc.payment.PaymentDtos.PaymentDto;
import com.pnc.payment.PaymentDtos.PaymentMethodDto;
import com.pnc.reservation.Reservation;
import com.pnc.reservation.ReservationRepository;
import com.pnc.reservation.ReservationStatus;

/**
 * 담당: 조우현 - 결제
 * - 결제 수단(빌링키) 등록/조회/삭제
 * - 예약 결제(선불) 승인
 * - 출차 및 자동 후불 정산(Express Pay): 예약 시간을 넘겨도 앱 조작 없이 초과 요금 자동 결제
 * - 예약 취소 시 환불
 */
@Service
public class PaymentService {

    public static final String PAY_CARD = "CARD";
    public static final String PAY_ONSITE = "ONSITE";
    public static final String TIMING_PREPAY = "PREPAY";
    public static final String TIMING_POSTPAY = "POSTPAY";
    public static final String CATEGORY_PREPAY = "PREPAY";
    public static final String CATEGORY_POSTPAY = "POSTPAY";
    public static final String CATEGORY_OVERTIME = "OVERTIME";

    private final PaymentMethodRepository methodRepository;
    private final PaymentRepository paymentRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final GuestRepository guestRepository;
    private final TossPaymentsClient tossClient;
    private final FeeCalculator feeCalculator;
    private final PncProperties props;
    private final TransactionTemplate tx;

    /** 같은 예약에 대한 중복 출차 정산 방지 */
    private final Set<Long> checkoutInProgress = ConcurrentHashMap.newKeySet();

    public PaymentService(PaymentMethodRepository methodRepository, PaymentRepository paymentRepository,
                          ReservationRepository reservationRepository, UserRepository userRepository,
                          GuestRepository guestRepository, TossPaymentsClient tossClient,
                          FeeCalculator feeCalculator, PncProperties props,
                          PlatformTransactionManager transactionManager) {
        this.methodRepository = methodRepository;
        this.paymentRepository = paymentRepository;
        this.reservationRepository = reservationRepository;
        this.userRepository = userRepository;
        this.guestRepository = guestRepository;
        this.tossClient = tossClient;
        this.feeCalculator = feeCalculator;
        this.props = props;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ 결제 수단

    /** 토스 결제창(카드 등록) 호출 준비: customerKey 발급/조회 */
    public CardPrepareResponse prepareCard(AuthPrincipal p) {
        return tx.execute(status -> {
            String base = props.getBaseUrl();
            if (p.isUser()) {
                User u = userRepository.findById(p.userId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
                if (u.getCustomerKey() == null) u.assignCustomerKey(UUID.randomUUID().toString());
                return new CardPrepareResponse(props.getToss().getClientKey(), u.getCustomerKey(),
                        base + "/billing-success.html", base + "/billing-fail.html", u.getName(), u.getEmail());
            }
            Guest g = guestRepository.findById(p.guestId()).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            if (g.getCustomerKey() == null) g.assignCustomerKey(UUID.randomUUID().toString());
            return new CardPrepareResponse(props.getToss().getClientKey(), g.getCustomerKey(),
                    base + "/billing-success.html", base + "/billing-fail.html", "비회원", null);
        });
    }

    /** 결제 수단(빌링키) 등록 */
    public PaymentMethodDto registerCard(AuthPrincipal p, String authKey, String customerKey) {
        String expected = tx.execute(status -> p.isUser()
                ? userRepository.findById(p.userId()).map(User::getCustomerKey).orElse(null)
                : guestRepository.findById(p.guestId()).map(Guest::getCustomerKey).orElse(null));
        if (expected == null || !expected.equals(customerKey)) {
            throw new BusinessException(ErrorCode.CUSTOMER_KEY_MISMATCH);
        }
        // 외부 API 호출은 트랜잭션 밖에서
        TossPaymentsClient.BillingKeyResult r = tossClient.issueBillingKey(authKey, customerKey);
        return tx.execute(status -> {
            PaymentMethod m = methodRepository.save(
                    new PaymentMethod(p, customerKey, r.billingKey(), r.cardCompany(), r.cardNumber()));
            return PaymentMethodDto.from(m);
        });
    }

    public List<PaymentMethodDto> listMethods(AuthPrincipal p) {
        return activeMethods(p).stream().map(PaymentMethodDto::from).toList();
    }

    public void deleteMethod(AuthPrincipal p, Long methodId) {
        tx.executeWithoutResult(status -> {
            PaymentMethod m = methodRepository.findById(methodId)
                    .filter(x -> x.isOwnedBy(p) && x.isActive())
                    .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_METHOD_NOT_FOUND));
            m.deactivate();
        });
    }

    /**
     * 비회원 결제수단 정리 (로그아웃할 때, 그리고 다시 비회원 인증할 때 호출)
     * - 예약·결제 기록이 없는 수단: 행을 완전히 삭제
     * - 이미 잡은 카드 예약이 쓰는 수단: 목록에서만 숨김(is_active = false).
     *   출차 자동결제는 예약에 저장된 결제수단 번호로 결제하므로, 숨겨도 정산은 정상 진행됩니다.
     * @return 정리한 결제수단 수
     */
    public int removeGuestMethods(Long guestId) {
        if (guestId == null) return 0;
        Integer n = tx.execute(status -> {
            int count = 0;
            for (PaymentMethod m : methodRepository.findByGuestIdAndActiveTrueOrderByMethodIdDesc(guestId)) {
                boolean inUse = reservationRepository.existsByMethodId(m.getMethodId())
                        || paymentRepository.existsByMethod_MethodId(m.getMethodId());
                if (inUse) m.deactivate();
                else methodRepository.delete(m);
                count++;
            }
            return count;
        });
        return n == null ? 0 : n;
    }

    /** methodId 가 있으면 그 수단(본인 것), 없으면 가장 최근 등록 수단. 없으면 null */
    public PaymentMethod findUsableMethod(AuthPrincipal p, Long methodId) {
        if (methodId != null) {
            return methodRepository.findById(methodId)
                    .filter(m -> m.isOwnedBy(p) && m.isActive())
                    .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_METHOD_NOT_FOUND));
        }
        List<PaymentMethod> list = activeMethods(p);
        return list.isEmpty() ? null : list.get(0);
    }

    private List<PaymentMethod> activeMethods(AuthPrincipal p) {
        return p.isUser()
                ? methodRepository.findByUserIdAndActiveTrueOrderByMethodIdDesc(p.userId())
                : methodRepository.findByGuestIdAndActiveTrueOrderByMethodIdDesc(p.guestId());
    }

    // ------------------------------------------------------------------ 결제 승인

    /**
     * 예약에 대한 빌링 자동결제 1건 수행.
     * 결제 시도 기록(READY)을 먼저 커밋한 뒤 외부 결제를 호출하고, 결과(DONE/FAILED)를 다시 기록합니다.
     */
    public PaymentDto chargeReservation(Long reservationId, Long methodId, int amount, String category) {
        String orderId = "PNC" + reservationId + "-" + category + "-" + UUID.randomUUID().toString().substring(0, 8);
        Object[] ctx = tx.execute(status -> {
            Reservation r = reservationRepository.findById(reservationId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
            PaymentMethod m = methodRepository.findById(methodId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_METHOD_NOT_FOUND));
            Payment pay = paymentRepository.save(new Payment(r, m, PAY_CARD, category, amount, orderId));
            String orderName = "PNC 주차 " + r.getLot().getName() + " #" + reservationId + " (" + categoryLabel(category) + ")";
            return new Object[]{pay.getPayId(), m.getBillingKey(), m.getCustomerKey(), orderName};
        });
        Long payId = (Long) ctx[0];
        TossPaymentsClient.ChargeResult result = tossClient.charge((String) ctx[1], (String) ctx[2], amount, orderId,
                truncate((String) ctx[3], 100));
        return tx.execute(status -> {
            Payment pay = paymentRepository.findById(payId).orElseThrow();
            if (result.success()) {
                pay.markDone(result.paymentKey());
            } else {
                pay.markFailed(result.errorMessage() + (result.errorCode() == null ? "" : " [" + result.errorCode() + "]"));
            }
            return PaymentDto.from(pay, methodId);
        });
    }

    public List<PaymentDto> paymentsOf(Long reservationId) {
        return tx.execute(status -> paymentRepository.findByReservationId(reservationId).stream()
                .map(p -> PaymentDto.from(p, p.getMethod() == null ? null : p.getMethod().getMethodId()))
                .toList());
    }

    /** 예약 취소 시 완료된 카드 결제를 모두 취소(환불). 하나라도 실패하면 예외 */
    public int refundAll(Long reservationId, String reason) {
        List<Object[]> targets = tx.execute(status -> paymentRepository.findByReservationId(reservationId).stream()
                .filter(p -> "DONE".equals(p.getStatus()) && p.getPaymentKey() != null)
                .map(p -> new Object[]{p.getPayId(), p.getPaymentKey(), p.getAmount()})
                .toList());
        int refunded = 0;
        for (Object[] t : targets) {
            TossPaymentsClient.CancelResult cr = tossClient.cancel((String) t[1], reason);
            if (!cr.success()) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "환불 실패: " + cr.errorMessage());
            }
            Long payId = (Long) t[0];
            tx.executeWithoutResult(status -> paymentRepository.findById(payId).ifPresent(Payment::markCanceled));
            refunded += (Integer) t[2];
        }
        return refunded;
    }

    // ------------------------------------------------------------------ Express Pay

    /**
     * 출차 및 자동 후불 정산 (Express Pay)
     * - 선불(PREPAY): 초과 시간 요금만 등록 카드로 자동 결제
     * - 후불 카드(POSTPAY+CARD): 예약 요금 + 초과 요금을 출차 시 한 번에 자동 결제
     * - 후불 현장(POSTPAY+ONSITE): 자동 결제 없이 현장 결제 금액 안내
     */
    public CheckoutResponse checkout(AuthPrincipal p, CheckoutRequest req) {
        Long reservationId = req.reservationId();
        if (!checkoutInProgress.add(reservationId)) {
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT, "이미 출차 정산이 진행 중입니다.");
        }
        try {
            return doCheckout(p, reservationId, req.exitTime() == null ? LocalDateTime.now() : req.exitTime());
        } finally {
            checkoutInProgress.remove(reservationId);
        }
    }

    private record CheckoutPlan(Long reservationId, LocalDateTime reservedEnd, int overtimeMinutes, int overtimeHours,
                                int overtimeFee, int chargeAmount, int onsiteAmount, String payTiming, String payMethod,
                                Long methodId) {
    }

    private CheckoutResponse doCheckout(AuthPrincipal p, Long reservationId, LocalDateTime exitTime) {
        CheckoutPlan plan = tx.execute(status -> {
            Reservation r = reservationRepository.findById(reservationId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
            if (!r.isOwnedBy(p)) throw new BusinessException(ErrorCode.FORBIDDEN);
            if (r.getStatus() == ReservationStatus.CHECKED_OUT) throw new BusinessException(ErrorCode.ALREADY_CHECKED_OUT);
            if (r.getStatus() != ReservationStatus.CONFIRMED) throw new BusinessException(ErrorCode.RESERVATION_NOT_ACTIVE);

            // 초과 요금: 유예 10분 이내 0원, 넘으면 주차장별 추가단위시간으로 올림 x 추가단위요금 (공공데이터 기준)
            LocalDateTime end = r.reservedEnd();
            long overMin = Math.max(0, Duration.between(end, exitTime).toMinutes());
            int overtimeMinutes = (int) overMin;
            long chargeableMin = overMin > props.getReservation().getGraceMinutes() ? overMin : 0;
            int overtimeHours = (int) ((chargeableMin + 59) / 60);   // 응답 호환용 (요금 계산에는 쓰지 않음)

            FeeInfo fee = feeCalculator.feeFor(r.getLot(), r.getVisitDate());
            OvertimeFee.Rule rule = OvertimeFee.ruleFor(r.getLot().getAddUnitMinutes(), r.getLot().getAddUnitFee(),
                    fee.hourlyFee(), props.getReservation().getOvertimeUnitMinutes(), props.getReservation().getOvertimeUnitFee());
            int overtimeFee = OvertimeFee.calculate(overMin, props.getReservation().getGraceMinutes(), rule,
                    r.getLot().isFree()).fee();

            int charge = 0;
            int onsite = 0;
            if (TIMING_PREPAY.equals(r.getPayTiming())) {
                charge = overtimeFee;
            } else if (PAY_CARD.equals(r.getPayMethod())) {
                charge = r.getTotalFee() + overtimeFee;
            } else {
                onsite = r.getTotalFee() + overtimeFee;
            }

            Long methodId = r.getMethodId();
            if (charge > 0 && methodId == null) {
                PaymentMethod m = findUsableMethod(p, null);
                if (m == null) throw new BusinessException(ErrorCode.PAYMENT_METHOD_REQUIRED);
                methodId = m.getMethodId();
                r.useMethod(methodId);
            }
            return new CheckoutPlan(r.getReservationId(), end, overtimeMinutes, overtimeHours, overtimeFee, charge, onsite,
                    r.getPayTiming(), r.getPayMethod(), methodId);
        });

        PaymentDto payment = null;
        if (plan.chargeAmount() > 0) {
            String category = TIMING_PREPAY.equals(plan.payTiming()) ? CATEGORY_OVERTIME : CATEGORY_POSTPAY;
            payment = chargeReservation(reservationId, plan.methodId(), plan.chargeAmount(), category);
            if (!"DONE".equals(payment.status())) {
                return new CheckoutResponse(reservationId, false, ReservationStatus.CONFIRMED.name(), plan.reservedEnd(),
                        exitTime, plan.overtimeMinutes(), plan.overtimeHours(), plan.overtimeFee(), 0, 0,
                        plan.payTiming(), plan.payMethod(), payment,
                        "자동 결제에 실패했습니다: " + payment.errorReason() + " - 결제수단 확인 후 다시 시도해 주세요.");
            }
        } else if (plan.onsiteAmount() > 0) {
            payment = tx.execute(status -> {
                Reservation r = reservationRepository.findById(reservationId).orElseThrow();
                Payment pay = paymentRepository.save(new Payment(r, null, PAY_ONSITE, CATEGORY_POSTPAY, plan.onsiteAmount(),
                        "PNC" + reservationId + "-ONSITE-" + UUID.randomUUID().toString().substring(0, 8)));
                pay.markOnsitePending();
                return PaymentDto.from(pay, null);
            });
        }

        tx.executeWithoutResult(status -> reservationRepository.findById(reservationId)
                .ifPresent(r -> r.checkout(exitTime, plan.overtimeMinutes(), plan.overtimeFee())));

        String message;
        if (plan.chargeAmount() > 0) {
            message = plan.overtimeFee() > 0
                    ? "초과 " + plan.overtimeMinutes() + "분 요금 " + won(plan.overtimeFee()) + "이 포함되어 "
                    + won(plan.chargeAmount()) + "이 자동 결제되었습니다."
                    : won(plan.chargeAmount()) + "이 자동 결제되었습니다.";
        } else if (plan.onsiteAmount() > 0) {
            message = (plan.overtimeFee() > 0 ? "초과 " + plan.overtimeMinutes() + "분 요금 " + won(plan.overtimeFee()) + " 포함, " : "")
                    + "현장에서 " + won(plan.onsiteAmount()) + "을 결제해 주세요.";
        } else {
            message = "추가 요금 없이 출차가 완료되었습니다.";
        }
        return new CheckoutResponse(reservationId, true, ReservationStatus.CHECKED_OUT.name(), plan.reservedEnd(), exitTime,
                plan.overtimeMinutes(), plan.overtimeHours(), plan.overtimeFee(), plan.chargeAmount(), plan.onsiteAmount(),
                plan.payTiming(), plan.payMethod(), payment, message);
    }

    private static String won(int amount) {
        return String.format("%,d원", amount);
    }

    private static String categoryLabel(String category) {
        return switch (category) {
            case CATEGORY_PREPAY -> "선결제";
            case CATEGORY_OVERTIME -> "초과요금";
            default -> "후불정산";
        };
    }

    private static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
