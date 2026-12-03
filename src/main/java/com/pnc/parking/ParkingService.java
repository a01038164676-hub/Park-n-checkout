package com.pnc.parking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.config.PncProperties;
import com.pnc.payment.OvertimeFee;
import com.pnc.common.GeoUtil;
import com.pnc.parking.FeeCalculator.FeeInfo;
import com.pnc.parking.ParkingDtos.Center;
import com.pnc.parking.ParkingDtos.FeeDto;
import com.pnc.parking.ParkingDtos.LotDetail;
import com.pnc.parking.ParkingDtos.LotStatus;
import com.pnc.parking.ParkingDtos.LotSummary;
import com.pnc.parking.ParkingDtos.SearchResult;
import com.pnc.parking.external.KotsaParkingClient;
import com.pnc.reservation.Reservation;
import com.pnc.reservation.ReservationRepository;
import com.pnc.reservation.ReservationStatus;

/**
 * 담당: 김상윤 - 검색 (지도 드래그 조회, 상세/요금, 실시간 잔여면, 키워드 검색)
 * 외부 API(네이버 지오코딩, KOTSA)를 부르는 메서드는 트랜잭션을 걸지 않는다 → 외부 응답을 기다리는 동안 DB 커넥션을 잡지 않음.
 * (각 Repository 호출은 자체 짧은 트랜잭션으로 실행됨)
 */
@Service
public class ParkingService {

    private static final int MAP_LIMIT = 300;

    private final ParkingLotRepository lotRepository;
    private final PlaceRepository placeRepository;
    private final PlaceLotRepository placeLotRepository;
    private final ReservationRepository reservationRepository;
    private final FeeCalculator feeCalculator;
    private final KotsaParkingClient kotsaClient;
    private final LocationResolver locationResolver;
    private final PncProperties props;

    public ParkingService(ParkingLotRepository lotRepository, PlaceRepository placeRepository,
                          PlaceLotRepository placeLotRepository,
                          ReservationRepository reservationRepository, FeeCalculator feeCalculator,
                          KotsaParkingClient kotsaClient, LocationResolver locationResolver,
                          PncProperties props) {
        this.lotRepository = lotRepository;
        this.placeRepository = placeRepository;
        this.placeLotRepository = placeLotRepository;
        this.reservationRepository = reservationRepository;
        this.feeCalculator = feeCalculator;
        this.kotsaClient = kotsaClient;
        this.locationResolver = locationResolver;
        this.props = props;
    }

    /** 지도 화면 범위 내 주차장 (마커용, 요금 포함) */
    @Transactional(readOnly = true)
    public List<LotSummary> mapLots(double swLat, double swLng, double neLat, double neLng, LocalDate date) {
        double minLat = Math.min(swLat, neLat), maxLat = Math.max(swLat, neLat);
        double minLng = Math.min(swLng, neLng), maxLng = Math.max(swLng, neLng);
        LocalDate d = date == null ? LocalDate.now() : date;
        List<ParkingLot> lots = lotRepository.findInBounds(minLat, minLng, maxLat, maxLng, PageRequest.of(0, MAP_LIMIT));
        Map<Long, FeeInfo> fees = feeCalculator.feesFor(lots, d);
        List<LotSummary> result = new ArrayList<>(lots.size());
        for (ParkingLot lot : lots) {
            result.add(toSummary(lot, fees.get(lot.getLotId()), null));
        }
        return result;
    }

    /** 주차장 상세 + 선택 날짜 요금 + 14일 요금 캘린더 */
    @Transactional(readOnly = true)
    public LotDetail detail(Long lotId, LocalDate date) {
        ParkingLot lot = getLot(lotId);
        LocalDate d = date == null ? LocalDate.now() : date;
        FeeInfo fee = feeCalculator.feeFor(lot, d);
        List<FeeDto> upcoming = new ArrayList<>();
        LocalDate today = LocalDate.now();
        for (int i = 0; i < 14; i++) {
            FeeInfo f = feeCalculator.feeFor(lot, today.plusDays(i));
            upcoming.add(new FeeDto(f.applyDate(), f.hourlyFee(), f.dailyFee(), f.specialRate()));
        }
        OvertimeFee.Rule rule = OvertimeFee.ruleFor(lot.getAddUnitMinutes(), lot.getAddUnitFee(), fee.hourlyFee(),
                props.getReservation().getOvertimeUnitMinutes(), props.getReservation().getOvertimeUnitFee());
        String ruleSource = lot.isFree() ? "FREE" : rule.fromPublicData() ? "PUBLIC_DATA" : "ESTIMATED";
        return new LotDetail(lot.getLotId(), lot.getName(), lot.getAddress(), lot.getLatitude(), lot.getLongitude(),
                lot.getLotCategory(), lot.getLotType(), lot.getTotalSpaces(), lot.getReservableSpaces(),
                lot.isFree(), lot.isSuvAllowed(), lot.getOperInfo(), lot.getPhone(), lot.getSource(),
                lot.getKotsaCenterId() != null,
                new FeeDto(fee.applyDate(), fee.hourlyFee(), fee.dailyFee(), fee.specialRate()), upcoming,
                lot.isFree() ? 0 : rule.unitMinutes(), lot.isFree() ? 0 : rule.unitFee(), ruleSource);
    }

    /** 실시간 잔여면: KOTSA 연동 주차장이면 실시간 값, 아니면 내부 예약 현황으로 계산 */
    public LotStatus status(Long lotId) {
        ParkingLot lot = getLot(lotId);
        LocalDateTime now = LocalDateTime.now();
        int hour = now.getHour();
        List<Reservation> active = reservationRepository.findByLotDateAndStatuses(lot.getLotId(), now.toLocalDate(),
                List.of(ReservationStatus.CONFIRMED, ReservationStatus.PENDING_PAYMENT));
        // 예약 생성 시 용량 검사(ReservationService.assertCapacity)와 같은 기준: 10분 지난 결제대기 건은 제외
        LocalDateTime pendingCutoff = now.minusMinutes(10);
        int reservedNow = (int) active.stream()
                .filter(r -> r.getStatus() != ReservationStatus.PENDING_PAYMENT
                        || (r.getCreatedAt() != null && r.getCreatedAt().isAfter(pendingCutoff)))
                .filter(r -> r.occupiesHour(hour)).count();
        int remaining = Math.max(0, lot.getReservableSpaces() - reservedNow);

        Optional<KotsaParkingClient.Realtime> rt = kotsaClient.realtime(lot.getKotsaCenterId());
        if (rt.isPresent()) {
            KotsaParkingClient.Realtime r = rt.get();
            int total = r.totalSpaces() > 0 ? r.totalSpaces() : lot.getTotalSpaces();
            return new LotStatus(lot.getLotId(), "KOTSA_REALTIME", total, r.availableSpaces(),
                    lot.getReservableSpaces(), reservedNow, Math.min(remaining, r.availableSpaces()), now);
        }
        return new LotStatus(lot.getLotId(), "INTERNAL", lot.getTotalSpaces(), null,
                lot.getReservableSpaces(), reservedNow, remaining, now);
    }

    /**
     * 키워드 검색 (AI 검색을 끈 검색창)
     * 1) 장소(PLACE) 이름 -> 연관주차장(PLACE_LOT) -> 주차장 (거리순)
     * 2) 주차장 이름 직접 조회 (예: "강남역 공영주차장")
     * 3) 장소 이름·주소 -> 좌표 (네이버 지역 검색 / Geocoding / 공공데이터 주차장 위도·경도) -> 주변 주차장
     */
    public SearchResult keywordSearch(String keyword, LocalDate date) {
        return keywordSearch(keyword, date, null, null);
    }

    /** @param nearLat/nearLng 지금 보고 있는 지도 가운데 - 같은 이름 장소가 여러 곳이면 가까운 곳을 고름 */
    public SearchResult keywordSearch(String keyword, LocalDate date, Double nearLat, Double nearLng) {
        if (keyword == null || keyword.isBlank()) throw new BusinessException(ErrorCode.INVALID_INPUT, "검색어를 입력하세요.");
        String q = keyword.trim();
        LocalDate d = date == null ? LocalDate.now() : date;

        Optional<Place> place = locationResolver.findPlace(q);
        if (place.isPresent()) {
            Place p = place.get();
            List<PlaceLot> links = placeLotRepository.findByPlaceOrderByDistance(p.getPlaceId());
            Map<Long, FeeInfo> fees = feeCalculator.feesFor(links.stream().map(PlaceLot::getLot).toList(), d);
            List<LotSummary> lots = links.stream()
                    .map(pl -> toSummary(pl.getLot(), fees.get(pl.getLot().getLotId()), pl.getDistanceM()))
                    .toList();
            if (lots.isEmpty()) {
                lots = nearby(p.getLatitude(), p.getLongitude(), 1500, d);
            }
            return new SearchResult(q, "PLACE", new Center(p.getLatitude(), p.getLongitude(), p.getName()), lots);
        }

        List<ParkingLot> byName = lotRepository.findByNameContainingIgnoreCase(q, PageRequest.of(0, 50));
        if (!byName.isEmpty()) {
            ParkingLot first = byName.get(0);
            Map<Long, FeeInfo> fees = feeCalculator.feesFor(byName, d);
            List<LotSummary> lots = byName.stream().map(l -> toSummary(l, fees.get(l.getLotId()), null)).toList();
            return new SearchResult(q, "LOT_NAME", new Center(first.getLatitude(), first.getLongitude(), first.getName()), lots);
        }

        Optional<LocationResolver.Resolved> found = locationResolver.resolve(q, nearLat, nearLng);
        if (found.isPresent()) {
            Center c = found.get().center();
            return new SearchResult(q, found.get().source(), c, nearby(c.lat(), c.lng(), 1500, d));
        }
        return new SearchResult(q, "NONE", null, List.of());
    }

    /** 검색어를 좌표로 변환 (LocationResolver: 장소 목록 -> 네이버 지역 검색 -> 주소 -> 공공데이터 주차장 위도·경도) */
    public Optional<Center> resolveLocation(String keyword) {
        return resolveLocation(keyword, null, null);
    }

    public Optional<Center> resolveLocation(String keyword, Double nearLat, Double nearLng) {
        return locationResolver.resolve(keyword, nearLat, nearLng).map(LocationResolver.Resolved::center);
    }

    /** 좌표 기준 반경 내 주차장 (거리순) */
    @Transactional(readOnly = true)
    public List<LotSummary> nearby(double lat, double lng, int radiusMeters, LocalDate date) {
        double dLat = GeoUtil.latDelta(radiusMeters);
        double dLng = GeoUtil.lngDelta(lat, radiusMeters);
        LocalDate d = date == null ? LocalDate.now() : date;
        List<ParkingLot> lots = lotRepository.findInBounds(lat - dLat, lng - dLng, lat + dLat, lng + dLng,
                PageRequest.of(0, 1000));
        List<ParkingLot> inRadius = new ArrayList<>();
        List<Integer> dists = new ArrayList<>();
        for (ParkingLot lot : lots) {
            int dist = (int) Math.round(GeoUtil.distanceMeters(lat, lng, lot.getLatitude(), lot.getLongitude()));
            if (dist <= radiusMeters) {
                inRadius.add(lot);
                dists.add(dist);
            }
        }
        Map<Long, FeeInfo> fees = feeCalculator.feesFor(inRadius, d);
        List<LotSummary> result = new ArrayList<>();
        for (int i = 0; i < inRadius.size(); i++) {
            ParkingLot lot = inRadius.get(i);
            result.add(toSummary(lot, fees.get(lot.getLotId()), dists.get(i)));
        }
        result.sort(Comparator.comparingInt((LotSummary s) -> s.distanceM() == null ? Integer.MAX_VALUE : s.distanceM()));
        return result;
    }

    public ParkingLot getLot(Long lotId) {
        return lotRepository.findById(lotId).orElseThrow(() -> new BusinessException(ErrorCode.LOT_NOT_FOUND));
    }

    /** 주차장 목록 -> 오늘(지정일) 요금이 들어간 요약 (거리 없음). 즐겨찾기 목록에서 사용 */
    public Map<Long, LotSummary> summaries(List<ParkingLot> lots, LocalDate date) {
        Map<Long, FeeInfo> fees = feeCalculator.feesFor(lots, date == null ? LocalDate.now() : date);
        Map<Long, LotSummary> out = new java.util.LinkedHashMap<>();
        for (ParkingLot lot : lots) out.put(lot.getLotId(), toSummary(lot, fees.get(lot.getLotId()), null));
        return out;
    }

    LotSummary toSummary(ParkingLot lot, FeeInfo fee, Integer distanceM) {
        return new LotSummary(lot.getLotId(), lot.getName(), lot.getAddress(), lot.getLatitude(), lot.getLongitude(),
                fee.hourlyFee(), fee.dailyFee(), lot.isFree(), lot.getLotCategory(), lot.isSuvAllowed(),
                lot.getReservableSpaces(), distanceM, lot.getLotType(), lot.getTotalSpaces(), lot.getOperInfo(),
                lot.getPhone(), lot.getSource());
    }
}
