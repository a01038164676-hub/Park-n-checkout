package com.pnc.reservation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.pnc.auth.AuthPrincipal;
import com.pnc.auth.GuestRepository;
import com.pnc.auth.UserRepository;
import com.pnc.common.BusinessException;
import com.pnc.common.CarType;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;
import com.pnc.parking.FeeCalculator;
import com.pnc.parking.FeeCalculator.FeeInfo;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.parking.external.KotsaParkingClient;
import com.pnc.payment.PaymentDtos.PaymentDto;
import com.pnc.payment.PaymentMethod;
import com.pnc.payment.PaymentService;
import com.pnc.payment.discount.DiscountCalculator;
import com.pnc.payment.discount.DiscountCalculator.DiscountResult;
import com.pnc.payment.discount.DiscountContext;
import com.pnc.reservation.ReservationDtos.CancelResponse;
import com.pnc.reservation.ReservationDtos.CreateRequest;
import com.pnc.reservation.ReservationDtos.QuoteResponse;
import com.pnc.reservation.ReservationDtos.ReservationResponse;

/**
 * 담당: 김상윤(예약 생성·상태·취소/환불) / 조우현(DB 락 기반 오버부킹 방지)
 *
 * [동시성 제어]
 * 1) 주차장 행에 비관적 쓰기 락(SELECT ... FOR UPDATE) 획득 -> 같은 주차장 예약 요청은 직렬화
 * 2) 락을 잡은 상태에서 방문일·시간대별 점유 수를 다시 계산
 * 3) 모든 시간대에서 '예약 가능 면수' 미만일 때만 INSERT 후 커밋 (커밋 시 락 해제)
 * => 동시에 마지막 1자리에 요청이 몰려도 정확히 1건만 성공합니다.
 */
@Service
public class ReservationService {

    /** 선불 결제 진행 중(PENDING_PAYMENT) 상태가 이 시간 넘게 유지되면 자리 점유에서 제외 */
    private static final long PENDING_HOLD_MINUTES = 10;

    private final ReservationRepository reservationRepository;
    private final ParkingLotRepository lotRepository;
    private final UserRepository userRepository;
    private final GuestRepository guestRepository;
    private final FeeCalculator feeCalculator;
    private final DiscountCalculator discountCalculator;
    private final PaymentService paymentService;
    private final KotsaParkingClient kotsaClient;
    private final TransactionTemplate tx;
    private final PncProperties props;

    public ReservationService(ReservationRepository reservationRepository, ParkingLotRepository lotRepository,
                              UserRepository userRepository, GuestRepository guestRepository,
                              FeeCalculator feeCalculator, DiscountCalculator discountCalculator,
                              PaymentService paymentService, KotsaParkingClient kotsaClient,
                              PlatformTransactionManager transactionManager, PncProperties props) {
        this.reservationRepository = reservationRepository;
        this.lotRepository = lotRepository;
        this.userRepository = userRepository;
        this.guestRepository = guestRepository;
        this.feeCalculator = feeCalculator;
        this.discountCalculator = discountCalculator;
        this.paymentService = paymentService;
        this.kotsaClient = kotsaClient;
        this.tx = new TransactionTemplate(transactionManager);
        this.props = props;
    }

    /** 결과 + 성공 여부 (선불 결제 실패 시 success=false) */
    public record CreateResult(boolean success, String message, ReservationResponse reservation) {
    }

    // ------------------------------------------------------------------ 요금 미리보기

    public QuoteResponse quote(AuthPrincipal p, Long lotId, LocalDate visitDate, int usageHours, String carTypeParam) {
        if (usageHours < 1 || usageHours > 24) throw new BusinessException(ErrorCode.INVALID_RESERVATION_TIME, "이용 시간은 1~24시간입니다.");
        ParkingLot lot = lotRepository.findById(lotId).orElseThrow(() -> new BusinessException(ErrorCode.LOT_NOT_FOUND));
        CarType carType = resolveCarType(p, carTypeParam);
        FeeInfo fee = feeCalculator.feeFor(lot, visitDate);
        DiscountResult d = calcDiscount(lot, fee, carType, visitDate, usageHours);
        return new QuoteResponse(lotId, visitDate, usageHours, carType.name(), fee.hourlyFee(), fee.dailyFee(),
                d.baseAmount(), d.discountAmount(), d.effectiveRate(), d.finalAmount(), d.applied());
    }

    // ------------------------------------------------------------------ 예약 생성

    public CreateResult create(AuthPrincipal p, CreateRequest req) {
        LocalDate visitDate = req.visitDate();
        int startHour = req.startHour();
        int hours = req.usageHours();
        validateTime(visitDate, startHour, hours);

        ParkingLot lotInfo = lotRepository.findById(req.lotId())
                .orElseThrow(() -> new BusinessException(ErrorCode.LOT_NOT_FOUND));
        CarType carType = resolveCarType(p, req.carType());
        String carNumber = resolveCarNumber(p, req.carNumber());
        if (carType.isLarge() && !lotInfo.isSuvAllowed()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이 주차장은 대형·SUV 차량 진입이 제한됩니다(기계식/타워형).");
        }

        String payTiming = req.payTiming();
        String payMethod = req.payMethod() == null || req.payMethod().isBlank() ? PaymentService.PAY_CARD : req.payMethod();
        if (PaymentService.TIMING_PREPAY.equals(payTiming)) payMethod = PaymentService.PAY_CARD;

        // 요금 + 복합 할인 자동 산출 (전략 패턴)
        FeeInfo fee = feeCalculator.feeFor(lotInfo, visitDate);
        DiscountResult discount = calcDiscount(lotInfo, fee, carType, visitDate, hours);
        int total = discount.finalAmount();

        // 결제수단 확인
        boolean prepayCharge = PaymentService.TIMING_PREPAY.equals(payTiming) && total > 0;
        boolean needsCard = prepayCharge || PaymentService.PAY_CARD.equals(payMethod) && total > 0;
        PaymentMethod method = (needsCard || req.methodId() != null) ? paymentService.findUsableMethod(p, req.methodId()) : null;
        if (needsCard && method == null) throw new BusinessException(ErrorCode.PAYMENT_METHOD_REQUIRED);
        Long methodId = method == null ? null : method.getMethodId();

        // 실시간 잔여면 보정 (오늘·곧 시작하는 예약이고 KOTSA 연동 주차장일 때)
        checkRealtime(lotInfo, visitDate, startHour);

        final String finalPayMethod = payMethod;
        ReservationStatus initial = prepayCharge ? ReservationStatus.PENDING_PAYMENT : ReservationStatus.CONFIRMED;

        // [DB 락 구간] 트랜잭션 안에서 락 -> 재검증 -> 저장
        //  1) 예약자(회원/비회원) 행 잠금: 같은 사람의 동시 요청(더블클릭, 여러 탭)을 한 줄로 세움
        //  2) 주차장 행 잠금: 같은 주차장 동시 요청을 한 줄로 세움 (오버부킹 방지)
        //  잠금 순서는 항상 예약자 -> 주차장 (교착 방지)
        Long reservationId = tx.execute(status -> {
            lockOwner(p);
            ParkingLot lot = lotRepository.findByIdForUpdate(req.lotId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.LOT_NOT_FOUND));
            assertNoDuplicate(carNumber, visitDate, startHour, hours);
            assertCapacity(lot, visitDate, startHour, hours);
            Reservation r = new Reservation(lot, p, visitDate, startHour, hours, carNumber, carType,
                    payTiming, finalPayMethod, methodId, discount.baseAmount(), discount.discountAmount(),
                    discount.effectiveRate(), discount.summary(), total, initial);
            return reservationRepository.save(r).getReservationId();
        });

        if (!prepayCharge) {
            String msg = PaymentService.PAY_ONSITE.equals(finalPayMethod)
                    ? "예약이 확정되었습니다. 출차 시 현장에서 결제해 주세요."
                    : (total == 0 ? "예약이 확정되었습니다." : "예약이 확정되었습니다. 출차 시 등록 카드로 자동 정산됩니다.");
            return new CreateResult(true, msg, get(p, reservationId));
        }

        // 선불 결제 (락 해제 후 외부 결제 호출 - 결제 지연이 다른 예약을 막지 않도록)
        PaymentDto pay = paymentService.chargeReservation(reservationId, methodId, total, PaymentService.CATEGORY_PREPAY);
        boolean paid = "DONE".equals(pay.status());
        tx.executeWithoutResult(status -> reservationRepository.findById(reservationId).ifPresent(r -> {
            if (paid) r.confirm();
            else r.markPaymentFailed();
        }));
        if (paid) {
            return new CreateResult(true, "결제가 완료되어 예약이 확정되었습니다.", get(p, reservationId));
        }
        return new CreateResult(false, "결제에 실패했습니다: " + pay.errorReason(), get(p, reservationId));
    }

    // ------------------------------------------------------------------ 조회

    public ReservationResponse get(AuthPrincipal p, Long reservationId) {
        ReservationResponse res = tx.execute(status -> {
            Reservation r = reservationRepository.findById(reservationId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
            if (!r.isOwnedBy(p)) throw new BusinessException(ErrorCode.FORBIDDEN);
            return toResponse(r, null);
        });
        List<PaymentDto> payments = paymentService.paymentsOf(reservationId);
        return withPayments(res, payments);
    }

    public List<ReservationResponse> list(AuthPrincipal p) {
        return list(p, null);
    }

    /**
     * 내 예약 목록
     * @param scope current = 나의 예약(진행 중/예정, 가까운 순), past = 과거예약조회(최근 순), 그 외 = 전체
     */
    public List<ReservationResponse> list(AuthPrincipal p, String scope) {
        LocalDateTime now = LocalDateTime.now();
        long after = props.getReservation().getHistoryAfterHours();
        return tx.execute(status -> {
            List<Reservation> list = p.isUser()
                    ? reservationRepository.findAllByUserId(p.userId())
                    : reservationRepository.findAllByGuestId(p.guestId());
            java.util.stream.Stream<Reservation> s = list.stream().filter(r -> !r.isHidden());
            if ("current".equalsIgnoreCase(scope)) {
                s = s.filter(r -> !r.isPast(now, after))
                        .sorted(java.util.Comparator.comparing((Reservation r) -> r.reservedStart()));
            } else if ("past".equalsIgnoreCase(scope)) {
                // 최근에 끝난 순 (취소 시각 / 출차 시각 / 이용 종료 시각)
                s = s.filter(r -> r.isPast(now, after))
                        .sorted(java.util.Comparator.comparing(Reservation::historyTime).reversed());
            }
            return s.map(r -> toResponse(r, List.of())).toList();
        });
    }

    /** 과거예약조회에서 선택한 예약 기록 삭제 (과거 예약만 가능, 결제 기록 보존을 위해 숨김 처리) */
    public int deleteHistory(AuthPrincipal p, List<Long> reservationIds) {
        LocalDateTime now = LocalDateTime.now();
        long after = props.getReservation().getHistoryAfterHours();
        Integer deleted = tx.execute(status -> {
            int count = 0;
            for (Long id : new java.util.LinkedHashSet<>(reservationIds)) {
                if (id == null) continue;
                Reservation r = reservationRepository.findById(id)
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
                if (!r.isOwnedBy(p)) throw new BusinessException(ErrorCode.FORBIDDEN);
                if (!r.isPast(now, after)) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT,
                            "진행 중인 예약은 삭제할 수 없습니다. 출차·취소가 끝났거나 이용 종료 후 " + after + "시간이 지난 예약만 삭제할 수 있습니다.");
                }
                if (!r.isHidden()) {
                    r.hideFromHistory(now);
                    count++;
                }
            }
            return count;
        });
        return deleted == null ? 0 : deleted;
    }

    // ------------------------------------------------------------------ 취소 / 환불

    public CancelResponse cancel(AuthPrincipal p, Long reservationId) {
        ReservationStatus current = tx.execute(status -> {
            Reservation r = reservationRepository.findById(reservationId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
            if (!r.isOwnedBy(p)) throw new BusinessException(ErrorCode.FORBIDDEN);
            if (r.getStatus() == ReservationStatus.CHECKED_OUT || r.getStatus() == ReservationStatus.CANCELLED) {
                throw new BusinessException(ErrorCode.RESERVATION_NOT_ACTIVE);
            }
            if (r.getStatus() == ReservationStatus.CONFIRMED && !r.reservedStart().isAfter(LocalDateTime.now())) {
                throw new BusinessException(ErrorCode.CANCEL_NOT_ALLOWED);
            }
            return r.getStatus();
        });

        int refunded = 0;
        if (current == ReservationStatus.CONFIRMED || current == ReservationStatus.PENDING_PAYMENT) {
            refunded = paymentService.refundAll(reservationId, "고객 예약 취소");
        }
        tx.executeWithoutResult(status -> reservationRepository.findById(reservationId).ifPresent(Reservation::cancel));
        String msg = refunded > 0 ? refunded + "원이 환불(결제 취소)되었습니다." : "예약이 취소되었습니다.";
        return new CancelResponse(reservationId, ReservationStatus.CANCELLED.name(), refunded, msg);
    }

    // ------------------------------------------------------------------ 내부

    private void validateTime(LocalDate visitDate, int startHour, int hours) {
        LocalDateTime now = LocalDateTime.now();
        if (visitDate.isBefore(now.toLocalDate())) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_TIME, "지난 날짜는 예약할 수 없습니다.");
        }
        if (visitDate.isAfter(now.toLocalDate().plusDays(60))) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_TIME, "60일 이내 날짜만 예약할 수 있습니다.");
        }
        if (startHour + hours > 24) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_TIME, "예약은 당일 24시 이전에 끝나야 합니다.");
        }
        if (visitDate.equals(now.toLocalDate()) && startHour < now.getHour()) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_TIME, "이미 지난 시간은 예약할 수 없습니다.");
        }
    }

    private void lockOwner(AuthPrincipal p) {
        if (p.isUser()) userRepository.findByIdForUpdate(p.userId());
        else if (p.guestId() != null) guestRepository.findByIdForUpdate(p.guestId());
    }

    /** 락을 잡은 상태에서 호출: 같은 차량이 같은 시간에 이미 잡아 둔 예약이 있으면 거절 (다른 주차장 포함) */
    private void assertNoDuplicate(String carNumber, LocalDate date, int startHour, int hours) {
        String car = normalizeCar(carNumber);
        if (car.isEmpty()) return;
        LocalDateTime staleBefore = LocalDateTime.now().minusMinutes(PENDING_HOLD_MINUTES);
        reservationRepository.findOverlappingByCar(car, date, startHour, startHour + hours,
                        List.of(ReservationStatus.CONFIRMED, ReservationStatus.PENDING_PAYMENT)).stream()
                .filter(r -> r.getStatus() == ReservationStatus.CONFIRMED || r.getCreatedAt().isAfter(staleBefore))
                .findFirst()
                .ifPresent(r -> {
                    throw new BusinessException(ErrorCode.DUPLICATE_RESERVATION, String.format(
                            "%s 차량은 %s %02d:00~%02d:00 에 이미 '%s' 예약(번호 %d)이 있습니다. 시간을 바꾸거나 기존 예약을 취소해 주세요.",
                            carNumber, r.getVisitDate(), r.getStartHour(), r.getStartHour() + r.getUsageHours(),
                            r.getLot().getName(), r.getReservationId()));
                });
    }

    /** 차량 번호 비교용: 공백 제거 ("12가 3456" == "12가3456") */
    static String normalizeCar(String carNumber) {
        return carNumber == null ? "" : carNumber.replace(" ", "").trim();
    }

    /** 락을 잡은 상태에서 호출: 각 시간대 점유 수가 예약 가능 면수 미만인지 확인 */
    private void assertCapacity(ParkingLot lot, LocalDate date, int startHour, int hours) {
        LocalDateTime staleBefore = LocalDateTime.now().minusMinutes(PENDING_HOLD_MINUTES);
        List<Reservation> existing = reservationRepository.findByLotDateAndStatuses(lot.getLotId(), date,
                List.of(ReservationStatus.CONFIRMED, ReservationStatus.PENDING_PAYMENT)).stream()
                .filter(r -> r.getStatus() == ReservationStatus.CONFIRMED || r.getCreatedAt().isAfter(staleBefore))
                .toList();
        int capacity = lot.getReservableSpaces();
        for (int h = startHour; h < startHour + hours; h++) {
            final int hour = h;
            long occupied = existing.stream().filter(r -> r.occupiesHour(hour)).count();
            if (occupied >= capacity) {
                throw new BusinessException(ErrorCode.PARKING_FULL,
                        String.format("%02d:00~%02d:00 시간대의 예약 가능 자리(%d면)가 모두 찼습니다.", hour, hour + 1, capacity));
            }
        }
    }

    private void checkRealtime(ParkingLot lot, LocalDate visitDate, int startHour) {
        if (lot.getKotsaCenterId() == null) return;
        LocalDateTime now = LocalDateTime.now();
        if (!visitDate.equals(now.toLocalDate()) || startHour > now.getHour() + 1) return;
        kotsaClient.realtime(lot.getKotsaCenterId()).ifPresent(rt -> {
            if (rt.availableSpaces() <= 0) throw new BusinessException(ErrorCode.PARKING_FULL_REALTIME);
        });
    }

    private DiscountResult calcDiscount(ParkingLot lot, FeeInfo fee, CarType carType, LocalDate date, int hours) {
        int base = FeeCalculator.baseAmount(fee, hours);
        return discountCalculator.calculate(new DiscountContext(carType, lot.isPublicLot(), date, hours, base));
    }

    private CarType resolveCarType(AuthPrincipal p, String param) {
        if (param != null && !param.isBlank()) return CarType.from(param);
        CarType registered = p.isUser()
                ? userRepository.findById(p.userId()).map(u -> u.getCarType()).orElse(null)
                : guestRepository.findById(p.guestId()).map(g -> g.getCarType()).orElse(null);
        return registered == null ? CarType.GENERAL : registered;
    }

    private String resolveCarNumber(AuthPrincipal p, String param) {
        if (param != null && !param.isBlank()) return param.trim();
        String registered = p.isUser()
                ? userRepository.findById(p.userId()).map(u -> u.getCarNumber()).orElse(null)
                : guestRepository.findById(p.guestId()).map(g -> g.getCarNumber()).orElse(null);
        if (registered == null || registered.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "차량 번호를 입력하거나 회원 정보에 차량을 등록해 주세요.");
        }
        return registered;
    }

    private ReservationResponse toResponse(Reservation r, List<PaymentDto> payments) {
        ParkingLot lot = r.getLot();
        boolean cancellable = (r.getStatus() == ReservationStatus.CONFIRMED && r.reservedStart().isAfter(LocalDateTime.now()))
                || r.getStatus() == ReservationStatus.PAYMENT_FAILED;
        return new ReservationResponse(r.getReservationId(), lot.getLotId(), lot.getName(), lot.getAddress(),
                r.getVisitDate(), r.getStartHour(), r.getUsageHours(), r.reservedStart(), r.reservedEnd(),
                r.getCarNumber(), r.getCarType().name(), r.getPayTiming(), r.getPayMethod(), r.getMethodId(),
                r.getBaseFee(), r.getDiscountAmount(), r.getDiscountRate(), r.getDiscountDetail(), r.getTotalFee(),
                r.getStatus().name(), r.getOvertimeMinutes(), r.getOvertimeFee(), r.getCheckoutAt(), r.getCreatedAt(),
                cancellable, r.isPast(LocalDateTime.now(), props.getReservation().getHistoryAfterHours()),
                payments == null ? List.of() : payments);
    }

    private static ReservationResponse withPayments(ReservationResponse x, List<PaymentDto> payments) {
        return new ReservationResponse(x.reservationId(), x.lotId(), x.lotName(), x.lotAddress(), x.visitDate(),
                x.startHour(), x.usageHours(), x.startAt(), x.endAt(), x.carNumber(), x.carType(), x.payTiming(),
                x.payMethod(), x.methodId(), x.baseFee(), x.discountAmount(), x.discountRate(), x.discountDetail(),
                x.totalFee(), x.status(), x.overtimeMinutes(), x.overtimeFee(), x.checkoutAt(), x.createdAt(),
                x.cancellable(), x.past(), payments);
    }
}
