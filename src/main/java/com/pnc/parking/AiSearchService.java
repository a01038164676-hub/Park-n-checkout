package com.pnc.parking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.pnc.common.CarType;
import com.pnc.common.GeoUtil;
import com.pnc.parking.FeeCalculator.FeeInfo;
import com.pnc.parking.ParkingDtos.AiSearchRequest;
import com.pnc.parking.ParkingDtos.AiSearchResult;
import com.pnc.parking.ParkingDtos.Center;
import com.pnc.parking.ParkingDtos.LotSummary;
import com.pnc.parking.ParkingDtos.SearchCriteria;
import com.pnc.parking.ParkingDtos.StageCounts;
import com.pnc.parking.external.GeminiClient;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/**
 * LLM 자연어 맞춤 주차장 검색 (POST /parking/search/ai)
 *
 * 반드시 아래 순서로 진행합니다. 각 단계는 앞 단계의 결과만 받아서 걸러냅니다.
 *  1단계  키워드: LLM(Gemini, 사용할 수 없으면 규칙 파서)이 문장에서 핵심 키워드를 뽑고,
 *         그 키워드 조건(공영/민영, 무료/유료, 요금 상한, 차종, 24시간, 노상/노외/부설, 주차장 이름 …)에 맞는 주차장을 전체 DB 에서 찾음
 *  2단계  반경: 1단계 결과 중 위치 키워드(예: 용산역) 기준 반경 1,000m 안의 주차장만 남김
 *  3단계  정렬: 2단계 결과를 사용자가 고른 순서로 (검색 결과 머리의 정렬 메뉴)
 *         - AI 추천순(기본): 문장에서 읽은 의도대로 ('저렴한' → 저렴한 순, '가까운' → 거리순, '자리 많은' → 예약 가능 자리 많은 순,
 *           언급이 없으면 요금과 거리를 함께 고려)
 *         - 거리순 / 저렴한순 / 높은가격순
 */
@Service
public class AiSearchService {

    /** 2단계 반경 - 실제로 범위를 바꿔 가며 확인한 결과, 결과가 비는 것을 막기 위해 1km 로 고정 */
    static final int STAGE2_RADIUS = 1000;
    /** 1km 안 결과는 화면에서 정렬을 바꿀 수 있도록 거의 다 보냄 (아주 붐비는 곳만 잘림) */
    static final int RESULT_LIMIT = 300;
    static final List<String> SORTS = List.of("AI", "DISTANCE", "PRICE_ASC", "PRICE_DESC");

    private final GeminiClient geminiClient;
    private final ParkingService parkingService;
    private final ParkingLotRepository lotRepository;
    private final FeeCalculator feeCalculator;
    private final EntityManager em;

    public AiSearchService(GeminiClient geminiClient, ParkingService parkingService, ParkingLotRepository lotRepository,
                           FeeCalculator feeCalculator, EntityManager em) {
        this.geminiClient = geminiClient;
        this.parkingService = parkingService;
        this.lotRepository = lotRepository;
        this.feeCalculator = feeCalculator;
        this.em = em;
    }

    @Transactional(readOnly = true)
    public AiSearchResult search(AiSearchRequest req) {
        String query = req.query().trim();

        // ---------------------------------------------------------------- 1단계: 키워드 분석
        String engine;
        SearchCriteria criteria;
        Optional<GeminiClient.FunctionCallResult> llm = geminiClient.extractSearchParams(query);
        if (llm.isPresent()) {
            criteria = fromLlmArgs(llm.get().args(), query);
            engine = "GEMINI(" + llm.get().model() + ")";
        } else {
            criteria = ruleBasedParse(query);
            engine = "RULE";
        }

        // 2단계의 중심: 위치 키워드 -> 좌표 (장소 목록 -> 네이버 지역 검색 -> 주소 -> 공공데이터 주차장 위도·경도).
        // 위치를 말했는데 못 찾으면 엉뚱한 곳(지금 지도 위치)을 검색하지 않고 멈춤.
        // 위치를 말하지 않았거나 "내 주변"이면 지금 보고 있는 지도 위치.
        Center center = null;
        String note = null;
        String sort0 = normalizeSort(req.sort());
        if (criteria.locationKeyword() != null && !criteria.locationKeyword().isBlank()) {
            center = parkingService.resolveLocation(criteria.locationKeyword(), req.lat(), req.lng()).orElse(null);
            if (center == null) {
                return new AiSearchResult(query, engine, criteria, null, List.of(),
                        "'" + criteria.locationKeyword() + "' 위치를 찾지 못했습니다. 역 이름, 건물 이름이나 주소로 다시 입력해 주세요.",
                        sortLabel(sort0, criteria.sortBy()), new StageCounts(0, 0, 0), sort0, aiBasis(criteria.sortBy()), List.of());
            }
        }
        if (center == null && req.lat() != null && req.lng() != null) {
            center = new Center(req.lat(), req.lng(), "지금 지도 위치");
        }
        String sort = normalizeSort(req.sort());
        String aiBasis = aiBasis(criteria.sortBy());
        if (center == null) {
            return new AiSearchResult(query, engine, criteria, null, List.of(),
                    "검색할 위치를 알 수 없습니다. '용산역 주변'처럼 장소를 함께 입력해 주세요.", sortLabel(sort, criteria.sortBy()),
                    new StageCounts(0, 0, 0), sort, aiBasis, List.of());
        }

        // 1단계: 키워드 조건에 맞는 주차장 (전체 DB, 위치 무관)
        List<Stage1Row> stage1 = stage1(criteria);

        // ---------------------------------------------------------------- 2단계: 1단계 결과 중 반경 1km
        Map<Long, Integer> stage2 = stage2(stage1, center);

        // ---------------------------------------------------------------- 3단계: 2단계 결과를 고른 순서로
        List<LotSummary> lots = stage3(stage2, criteria);
        int found = lots.size();
        List<LotSummary> ai = aiOrder(lots, criteria.sortBy());
        lots = "AI".equals(sort) ? ai : sorted(lots, sort);
        if (lots.size() > RESULT_LIMIT) lots = new ArrayList<>(lots.subList(0, RESULT_LIMIT));
        Set<Long> shown = new java.util.HashSet<>();
        for (LotSummary l : lots) shown.add(l.lotId());
        List<Long> aiIds = ai.stream().map(LotSummary::lotId).filter(shown::contains).toList();
        String label = sortLabel(sort, criteria.sortBy());

        StageCounts counts = new StageCounts(stage1.size(), found, lots.size());
        String where = "'" + (criteria.locationKeyword() != null && note == null ? criteria.locationKeyword() : "지도 위치") + "'";
        String result;
        if (stage1.isEmpty()) {
            result = "1단계: 키워드 조건(" + conditionText(criteria) + ")에 맞는 주차장이 없습니다. 조건을 줄여 보세요.";
        } else if (found == 0) {
            result = "1단계 조건에 맞는 주차장 " + n(stage1.size()) + "곳 중 " + where + " 반경 1km 안에는 없습니다. 장소를 바꿔 보세요.";
        } else {
            result = "1단계 조건 일치 " + n(stage1.size()) + "곳 → 2단계 " + where + " 1km 안 " + n(found) + "곳 → 3단계 " + label
                    + (found > lots.size() ? " (상위 " + lots.size() + "곳)" : "");
        }
        String message = note == null ? result : note + " " + result;
        return new AiSearchResult(query, engine, criteria, center, lots, message, label, counts, sort, aiBasis, aiIds);
    }

    private static String n(int v) {
        return String.format("%,d", v);
    }

    // ================================================================ 1단계

    /** 1단계 결과 한 줄 (가벼운 조회: 아이디·좌표·운영시간만) */
    record Stage1Row(Long lotId, double lat, double lng, String operInfo) {
    }

    private List<Stage1Row> stage1(SearchCriteria c) {
        Map<String, Object> params = new HashMap<>();
        String jpql = stage1Jpql(c, params);
        TypedQuery<Object[]> q = em.createQuery(jpql, Object[].class);
        params.forEach(q::setParameter);
        List<Stage1Row> rows = new ArrayList<>();
        for (Object[] r : q.getResultList()) {
            String oper = (String) r[3];
            if (c.open24h() && !isOpen24h(oper)) continue;   // 운영시간 문자열은 DB 에서 비교하기 어려워 여기서 확인
            rows.add(new Stage1Row((Long) r[0], ((Number) r[1]).doubleValue(), ((Number) r[2]).doubleValue(), oper));
        }
        return rows;
    }

    /** 1단계 조건 -> JPQL (테스트에서 조건이 빠짐없이 들어가는지 확인) */
    static String stage1Jpql(SearchCriteria c, Map<String, Object> params) {
        StringBuilder sb = new StringBuilder(
                "select l.lotId, l.latitude, l.longitude, l.operInfo from ParkingLot l where 1 = 1");
        if ("PUBLIC".equals(c.category())) sb.append(" and l.lotCategory like '%공영%'");
        else if ("PRIVATE".equals(c.category())) sb.append(" and l.lotCategory like '%민영%'");
        if ("FREE".equals(c.feeType())) sb.append(" and l.free = true");
        else if ("PAID".equals(c.feeType())) sb.append(" and l.free = false");
        if (c.maxHourlyFee() != null) {
            // 요금 정보가 없는(0원인데 무료가 아닌) 주차장은 '얼마 이하' 조건을 만족한다고 볼 수 없으므로 제외
            sb.append(" and (l.free = true or (l.baseHourlyFee > 0 and l.baseHourlyFee <= :maxFee))");
            params.put("maxFee", c.maxHourlyFee());
        }
        if (CarType.from(c.carType()).isLarge()) sb.append(" and l.suvAllowed = true");
        if (c.lotType() != null) {
            sb.append(" and l.lotType like :lotType");
            params.put("lotType", "%" + c.lotType() + "%");
        }
        if (c.reservableOnly()) sb.append(" and l.reservableSpaces > 0");
        if (c.nameKeyword() != null && !c.nameKeyword().isBlank()) {
            sb.append(" and (lower(l.name) like :nameKw or lower(l.address) like :nameKw)");
            params.put("nameKw", "%" + c.nameKeyword().toLowerCase() + "%");
        }
        return sb.toString();
    }

    // ================================================================ 2단계

    /** 1단계 결과 중 중심에서 1,000m 안 (lotId -> 거리 m) */
    static Map<Long, Integer> stage2(List<Stage1Row> stage1, Center center) {
        Map<Long, Integer> within = new LinkedHashMap<>();
        for (Stage1Row r : stage1) {
            int d = (int) Math.round(GeoUtil.distanceMeters(center.lat(), center.lng(), r.lat(), r.lng()));
            if (d <= STAGE2_RADIUS) within.put(r.lotId(), d);
        }
        return within;
    }

    // ================================================================ 3단계

    private List<LotSummary> stage3(Map<Long, Integer> stage2, SearchCriteria c) {
        if (stage2.isEmpty()) return new ArrayList<>();
        List<ParkingLot> entities = lotRepository.findAllById(stage2.keySet());
        Map<Long, FeeInfo> fees = feeCalculator.feesFor(entities, LocalDate.now());
        List<LotSummary> lots = new ArrayList<>();
        for (ParkingLot lot : entities) {
            LotSummary s = parkingService.toSummary(lot, fees.get(lot.getLotId()), stage2.get(lot.getLotId()));
            // 오늘 날짜 특별 요금이 상한을 넘으면 1단계 조건(요금 상한)에 맞지 않음
            if (c.maxHourlyFee() != null && !s.free() && s.hourlyFee() > c.maxHourlyFee()) continue;
            lots.add(s);
        }
        return lots;
    }

    // ---------------------------------------------------------------- 3단계 정렬

    static String normalizeSort(String s) {
        if (s == null) return "AI";
        String u = s.trim().toUpperCase();
        if (u.equals("PRICE") || u.equals("CHEAP")) u = "PRICE_ASC";
        return SORTS.contains(u) ? u : "AI";
    }

    static List<LotSummary> sorted(List<LotSummary> lots, String sort) {
        List<LotSummary> out = new ArrayList<>(lots);
        switch (sort) {
            case "DISTANCE" -> out.sort(nearestFirst());
            case "PRICE_DESC" -> out.sort(priciestFirst());
            default -> out.sort(cheapestFirst());
        }
        return out;
    }

    /** AI 추천순: 문장에서 읽은 정렬 의도대로 */
    static List<LotSummary> aiOrder(List<LotSummary> lots, String intent) {
        if ("PRICE".equals(intent)) return sorted(lots, "PRICE_ASC");
        if ("DISTANCE".equals(intent)) return sorted(lots, "DISTANCE");
        List<LotSummary> out = new ArrayList<>(lots);
        if ("SPACES".equals(intent)) {
            out.sort(Comparator.comparingInt(LotSummary::reservableSpaces).reversed().thenComparing(nearestFirst()));
            return out;
        }
        // 언급 없음: 요금 순위와 거리 순위를 반반 (둘 다 0~1 로 맞춤), 같으면 저렴한 순
        int n = out.size();
        if (n <= 1) return out;
        Map<Long, Double> score = new HashMap<>();
        List<LotSummary> byPrice = sorted(lots, "PRICE_ASC");
        List<LotSummary> byDist = sorted(lots, "DISTANCE");
        for (int i = 0; i < n; i++) {
            LotSummary l = byPrice.get(i);
            double p = priceTier(l) == 3 ? 1.0 : (double) i / (n - 1);   // 요금 정보 없음은 가장 뒤 취급
            score.merge(l.lotId(), p * 0.5, Double::sum);
        }
        for (int i = 0; i < n; i++) score.merge(byDist.get(i).lotId(), (double) i / (n - 1) * 0.5, Double::sum);
        out.sort(Comparator.comparingDouble((LotSummary l) -> score.get(l.lotId())).thenComparing(cheapestFirst()));
        return out;
    }

    static String aiBasis(String intent) {
        return switch (intent == null ? "" : intent) {
            case "PRICE" -> "문장에 '저렴한' → 저렴한 순";
            case "DISTANCE" -> "문장에 '가까운' → 거리순";
            case "SPACES" -> "문장에 '자리 여유' → 예약 가능 자리 많은 순";
            default -> "정렬 언급 없음 → 요금과 거리를 함께 고려";
        };
    }

    static String sortLabel(String sort, String intent) {
        return switch (sort) {
            case "DISTANCE" -> "거리순";
            case "PRICE_ASC" -> "저렴한순";
            case "PRICE_DESC" -> "높은가격순";
            default -> "AI 추천순 (" + aiBasis(intent).replaceAll("^.*→ ", "") + ")";
        };
    }

    /** 거리순: 가까운 순, 같은 거리면 저렴한 순 */
    static Comparator<LotSummary> nearestFirst() {
        return Comparator.comparingInt((LotSummary l) -> l.distanceM() == null ? Integer.MAX_VALUE : l.distanceM())
                .thenComparingInt(AiSearchService::priceTier)
                .thenComparingInt(AiSearchService::priceValue);
    }

    /**
     * 높은가격순: 1시간 요금 높은 순 → 하루 요금만 있는 곳(높은 순) → 무료 → 요금 정보 없음. 같은 요금이면 가까운 순.
     */
    static Comparator<LotSummary> priciestFirst() {
        return Comparator.comparingInt((LotSummary l) -> switch (priceTier(l)) { case 1 -> 0; case 2 -> 1; case 0 -> 2; default -> 3; })
                .thenComparing(Comparator.comparingInt(AiSearchService::priceValue).reversed())
                .thenComparingInt((LotSummary l) -> l.distanceM() == null ? Integer.MAX_VALUE : l.distanceM());
    }

    /**
     * 저렴한 순: 무료 → 1시간 요금 낮은 순 → (1시간 요금이 없고) 하루 요금만 있는 곳 → 요금 정보 없음.
     * 같은 요금이면 가까운 순.
     */
    static Comparator<LotSummary> cheapestFirst() {
        return Comparator.comparingInt(AiSearchService::priceTier)
                .thenComparingInt(AiSearchService::priceValue)
                .thenComparingInt((LotSummary l) -> l.distanceM() == null ? Integer.MAX_VALUE : l.distanceM());
    }

    static int priceTier(LotSummary l) {
        if (l.free()) return 0;
        if (l.hourlyFee() > 0) return 1;
        if (l.dailyFee() > 0) return 2;
        return 3;
    }

    static int priceValue(LotSummary l) {
        if (l.free()) return 0;
        if (l.hourlyFee() > 0) return l.hourlyFee();
        if (l.dailyFee() > 0) return l.dailyFee();
        return 0;
    }

    private static final Pattern TIME_RANGE = Pattern.compile("(\\d{1,2}):(\\d{2})~(\\d{1,2}):(\\d{2})");

    /** 운영시간 문자열의 시간대가 모두 00:00~24:00(또는 23:59, 같은 시각)이면 24시간 운영 */
    static boolean isOpen24h(String operInfo) {
        if (operInfo == null || operInfo.isBlank()) return false;
        Matcher m = TIME_RANGE.matcher(operInfo);
        boolean any = false;
        while (m.find()) {
            any = true;
            int open = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
            int close = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
            boolean allDay = (open == 0 && close >= 23 * 60 + 59) || open == close;
            if (!allDay) return false;
        }
        return any;
    }

    /** 1단계 조건 설명 (화면·메시지용) */
    static String conditionText(SearchCriteria c) {
        List<String> parts = new ArrayList<>();
        if ("PUBLIC".equals(c.category())) parts.add("공영");
        if ("PRIVATE".equals(c.category())) parts.add("민영");
        if ("FREE".equals(c.feeType())) parts.add("무료");
        if ("PAID".equals(c.feeType())) parts.add("유료(무료 제외)");
        if (c.maxHourlyFee() != null) parts.add("1시간 " + c.maxHourlyFee() + "원 이하");
        if (CarType.from(c.carType()).isLarge()) parts.add("대형차 가능");
        if (c.lotType() != null) parts.add(c.lotType());
        if (c.open24h()) parts.add("24시간 운영");
        if (c.reservableOnly()) parts.add("앱 예약 가능");
        if (c.nameKeyword() != null) parts.add("이름에 '" + c.nameKeyword() + "'");
        return parts.isEmpty() ? "추가 조건 없음" : String.join(", ", parts);
    }

    // ================================================================ LLM 결과 + 규칙 파서

    /** Gemini 가 준 값이 있으면 그 값을 쓰고, 비어 있는 값만 규칙 파서로 채움 (OR 로 섞지 않음) */
    SearchCriteria fromLlmArgs(JsonNode args, String query) {
        SearchCriteria rule = ruleBasedParse(query);

        List<String> keywords = new ArrayList<>();
        for (JsonNode k : args.path("keywords")) {
            String t = k.asText("").trim();
            if (!t.isEmpty() && !keywords.contains(t)) keywords.add(t);
        }
        if (keywords.isEmpty()) keywords = rule.keywords();

        boolean useCurrent = args.path("use_current_location").asBoolean(false) || rule.useCurrentLocation();
        String location = text(args, "location_keyword");
        if (location == null && !useCurrent) location = rule.locationKeyword();
        if (useCurrent) location = null;

        String nameKw = text(args, "name_keyword");
        if (nameKw != null && location != null && nameKw.equals(location)) nameKw = null;   // 위치를 이름 조건으로 중복 사용하지 않음

        String carType = text(args, "car_type");
        if (carType == null || "GENERAL".equalsIgnoreCase(carType)) carType = rule.carType();

        String category = upperOrNull(text(args, "category"));
        if (category == null || "ANY".equals(category)) category = rule.category();

        String feeType = upperOrNull(text(args, "fee_type"));
        if (feeType == null || "ANY".equals(feeType)) feeType = rule.feeType();

        String lotType = normalizeLotType(text(args, "lot_type"));
        if (lotType == null) lotType = rule.lotType();

        Integer maxFee = args.hasNonNull("max_hourly_fee") ? args.get("max_hourly_fee").asInt() : null;
        if (maxFee != null && maxFee <= 0) maxFee = null;
        if (maxFee == null) maxFee = rule.maxHourlyFee();
        if ("FREE".equals(feeType)) maxFee = null;

        boolean open24h = args.path("open_24h").asBoolean(false) || rule.open24h();
        boolean reservable = args.path("reservable_only").asBoolean(false) || rule.reservableOnly();

        String intent = upperOrNull(text(args, "sort_by"));
        if (intent == null || !List.of("PRICE", "DISTANCE", "SPACES").contains(intent)) intent = rule.sortBy();

        return new SearchCriteria(keywords, location, useCurrent, nameKw, CarType.from(carType).name(),
                normalizeCategory(category), normalizeFeeType(feeType), lotType, maxFee, open24h, reservable,
                STAGE2_RADIUS, intent);
    }

    private static final Pattern FEE_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(천|만)?\\s*원?\\s*(이하|이내|아래|까지)");
    private static final Pattern RADIUS_PATTERN = Pattern.compile("(\\d+)\\s*(m|미터|km|킬로)");
    private static final Pattern WALK_PATTERN = Pattern.compile("걸어서\\s*(\\d+)\\s*분");
    /** '무료 제외', '공영 말고', '무료가 아닌' 같은 부정 표현 */
    private static final String NEG = "\\s*(은|는|이|가|을|를|만|주차장|주차장은|주차장을)?\\s*(제외|빼고|뺀|말고|아닌|아니|없는|싫은)";
    private static final Pattern LARGE_CAR = Pattern.compile("대형\\s*(차|승용|세단|suv|SUV)|큰\\s*차|suv|승합", Pattern.CASE_INSENSITIVE);

    /** 위치 키워드에서 제외할 단어 (토큰 단위 완전 일치) */
    private static final Set<String> NOISE_TOKENS = Set.of(
            "근처", "주변", "인근", "부근", "주위", "가까운", "가장", "제일", "젤", "저렴한", "싼", "싸고", "저렴하고",
            "값싼", "가성비", "좋은", "주차장", "주차", "가능한", "가능", "할", "수", "있는", "곳", "데", "찾아줘",
            "찾아", "알려줘", "추천", "추천해줘", "해줘", "보여줘", "suv", "경차", "전기차", "친환경차", "승합차",
            "대형", "대형차", "큰", "무료", "유료", "공영", "민영", "민간", "사설", "공공", "좀", "내", "현재", "위치", "여기",
            "차", "자리", "예약", "예약되는", "거리", "이내", "이하", "정도", "쯤", "걸어서", "도보", "종일", "하루",
            "종일권", "월주차", "공짜", "노상", "노외", "부설", "제외", "빼고", "말고", "아닌", "없는",
            "24시간", "심야", "밤샘", "밤새", "여유", "여유로운", "여유있는", "넉넉한", "넉넉", "빈자리", "많은", "많고", "널널한",
            "비싼", "가능하고", "하는", "있고", "되는", "곳이", "데가", "어디", "어디야", "알려", "줘");

    /** 화면에 보여 줄 키워드에서 뺄 말 (문법 요소·요청 표현) */
    private static final Set<String> FILLER_TOKENS = Set.of(
            "근처", "주변", "인근", "부근", "주위", "좀", "곳", "데", "찾아줘", "찾아", "알려줘", "추천", "추천해줘",
            "해줘", "보여줘", "있는", "할", "수", "내", "어디", "어디야", "있어", "있나요", "주세요", "찾아주세요");

    /** 토큰 끝에 붙은 조사/표현 (앞에 2글자 이상 남을 때만 제거) */
    /* '로'·'을' 은 빼 둠: 을지로·테헤란로·헤이리마을 같은 장소 이름이 잘리지 않게 */
    private static final String[] SUFFIXES = {"근처에서", "근처", "주변에서", "주변에", "주변", "에서", "으로", "에", "의"};

    /** Gemini 를 사용할 수 없을 때(또는 Gemini 가 비워 둔 값)를 위한 규칙 기반 파서 */
    SearchCriteria ruleBasedParse(String query) {
        String q = query.trim();
        String lower = q.toLowerCase();

        // 차종: '대형마트' 같은 말은 차종이 아님
        String carType = CarType.GENERAL.name();
        Matcher large = LARGE_CAR.matcher(q);
        if (large.find()) {
            String m = large.group().toLowerCase();
            carType = m.contains("suv") ? CarType.SUV.name() : m.contains("승합") ? CarType.VAN.name() : CarType.LARGE.name();
        } else if (q.matches(".*중형\\s*(차|승용).*")) carType = CarType.MIDSIZE.name();
        else if (q.matches(".*소형\\s*(차|승용).*")) carType = CarType.SMALL.name();
        else if (q.contains("경차")) carType = CarType.COMPACT.name();
        else if (q.contains("전기차") || q.contains("전기 차") || q.contains("친환경차")) carType = CarType.EV.name();

        // 공영 / 민영 (부정 표현 포함)
        boolean pubWord = q.contains("공영");
        boolean privWord = q.contains("민영") || q.contains("민간") || q.contains("사설");
        boolean pubNeg = negated(q, "공영");
        boolean privNeg = negated(q, "민영") || negated(q, "민간") || negated(q, "사설");
        String category = "ANY";
        if (pubNeg && !privNeg) category = "PRIVATE";
        else if (privNeg && !pubNeg) category = "PUBLIC";
        else if (pubWord && !privWord) category = "PUBLIC";
        else if (privWord && !pubWord) category = "PRIVATE";

        // 무료 / 유료 (부정 표현 포함: '무료 제외' -> 유료만)
        String feeType = "ANY";
        if (negated(q, "무료") || negated(q, "공짜")) feeType = "PAID";
        else if (negated(q, "유료")) feeType = "FREE";
        else if (q.contains("유료")) feeType = "PAID";
        else if (q.contains("무료") || q.contains("공짜")) feeType = "FREE";

        String lotType = null;
        for (String t : new String[]{"노상", "노외", "부설"}) {
            if (q.contains(t) && !negated(q, t)) { lotType = t; break; }
        }

        boolean open24h = q.contains("24시간") || q.contains("24 시간") || q.contains("밤샘") || q.contains("밤새")
                || q.contains("심야");
        boolean reservable = q.contains("예약 가능") || q.contains("예약가능") || q.contains("예약되는") || q.contains("여유")
                || q.contains("빈자리") || q.contains("자리 많") || q.contains("자리많") || q.contains("넉넉");

        Integer maxFee = null;
        Matcher fm = FEE_PATTERN.matcher(q);
        if (fm.find()) {
            double v = Double.parseDouble(fm.group(1));
            String unit = fm.group(2);
            if ("천".equals(unit)) v *= 1000;
            else if ("만".equals(unit)) v *= 10000;
            maxFee = (int) v;
        }
        if ("FREE".equals(feeType)) maxFee = null;

        boolean useCurrent = q.contains("내 주변") || q.contains("현재 위치") || q.contains("여기") || q.contains("내 위치");

        // 위치 키워드: 조건 단어가 아닌 말이 이어진 첫 덩어리 (최대 4토큰).
        // 위치가 시작된 뒤 조건 단어가 나오면 거기서 끝냄 -> "서울시청 근처에 대형차 가능하고 …" 는 "서울시청" 만.
        // 도로 이름 뒤 번지는 남김 -> "세종대로 110 근처" 는 "세종대로 110"
        String cleaned = FEE_PATTERN.matcher(q).replaceAll(" ");
        cleaned = WALK_PATTERN.matcher(cleaned).replaceAll(" ");
        cleaned = RADIUS_PATTERN.matcher(cleaned).replaceAll(" ");
        cleaned = cleaned.replaceAll("[^0-9A-Za-z가-힣\\s-]", " ");
        List<String> kept = new ArrayList<>();
        for (String token : cleaned.trim().split("\\s+")) {
            String t = stripSuffix(token.replaceAll("^-+|-+$", ""));
            boolean houseNumber = t.matches("\\d+(-\\d+)?") && !kept.isEmpty()
                    && kept.get(kept.size() - 1).matches(".+(로|길|동|가|리)");
            boolean condition = t.isBlank() || NOISE_TOKENS.contains(t.toLowerCase())
                    || t.contains("주차") || t.contains("저렴") || t.matches("[0-9,.\\-]+(원|천원|만원|분|m|km)?")
                    || LARGE_CAR.matcher(t).matches();
            if (condition && !houseNumber) {
                if (kept.isEmpty()) continue;   // 위치 앞의 조건 단어는 건너뜀
                break;                          // 위치 뒤의 조건 단어에서 끝
            }
            kept.add(t);
            if (kept.size() >= 4) break;
        }
        String location = String.join(" ", kept).trim();
        if (location.length() < 2 || useCurrent) location = null;

        return new SearchCriteria(extractKeywords(q), location, useCurrent, null, carType, category, feeType, lotType,
                maxFee, open24h, reservable, STAGE2_RADIUS, sortIntent(q));
    }

    private static final Pattern INTENT_PRICE = Pattern.compile("저렴|가성비|최저가|(?<!비)싼|(?<!비)싸게|(?<!비)싸고|값싼");
    private static final Pattern INTENT_DISTANCE = Pattern.compile("가까운|가까이|가깝|제일 가까|가장 가까|걸어서|도보");
    private static final Pattern INTENT_SPACES = Pattern.compile("자리\\s*많|여유|넉넉|빈자리|널널");

    /** 문장의 정렬 의도 - 여러 개면 문장에서 먼저 나온 것 (AI 추천순의 기준) */
    static String sortIntent(String q) {
        String best = "BALANCED";
        int at = Integer.MAX_VALUE;
        for (Object[] e : new Object[][]{{"PRICE", INTENT_PRICE}, {"DISTANCE", INTENT_DISTANCE}, {"SPACES", INTENT_SPACES}}) {
            Matcher m = ((Pattern) e[1]).matcher(q);
            if (m.find() && m.start() < at) { at = m.start(); best = (String) e[0]; }
        }
        return best;
    }

    /** 화면 표시용 핵심 키워드: "용산역 주변에 저렴한 주차장" -> [용산역, 저렴한, 주차장] */
    static List<String> extractKeywords(String query) {
        Set<String> out = new LinkedHashSet<>();
        for (String token : query.replaceAll("[^0-9A-Za-z가-힣\\s]", " ").trim().split("\\s+")) {
            String t = stripSuffix(token);
            if (t.isBlank() || FILLER_TOKENS.contains(t)) continue;
            out.add(t);
            if (out.size() >= 8) break;
        }
        return new ArrayList<>(out);
    }

    private static String stripSuffix(String token) {
        for (String suffix : SUFFIXES) {
            if (token.endsWith(suffix) && token.length() - suffix.length() >= 2) {
                return token.substring(0, token.length() - suffix.length());
            }
        }
        return token;
    }

    /** word 바로 뒤에 부정 표현이 오는지 ('무료 제외', '공영은 빼고', '무료가 아닌') */
    static boolean negated(String q, String word) {
        return Pattern.compile(Pattern.quote(word) + NEG).matcher(q).find();
    }

    private static String upperOrNull(String s) {
        return s == null ? null : s.toUpperCase();
    }

    private static String normalizeCategory(String s) {
        return "PUBLIC".equals(s) || "PRIVATE".equals(s) ? s : "ANY";
    }

    private static String normalizeFeeType(String s) {
        return "FREE".equals(s) || "PAID".equals(s) ? s : "ANY";
    }

    private static String normalizeLotType(String s) {
        if (s == null) return null;
        if (s.contains("노상") || s.equalsIgnoreCase("ON_STREET")) return "노상";
        if (s.contains("노외") || s.equalsIgnoreCase("OFF_STREET")) return "노외";
        if (s.contains("부설") || s.equalsIgnoreCase("ANNEXED") || s.equalsIgnoreCase("BUILDING")) return "부설";
        return null;
    }

    private static String text(JsonNode node, String key) {
        JsonNode v = node.get(key);
        if (v == null || v.isNull()) return null;
        String s = v.asText();
        return s == null || s.isBlank() ? null : s.trim();
    }
}
