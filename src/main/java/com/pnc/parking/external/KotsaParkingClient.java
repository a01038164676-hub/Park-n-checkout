package com.pnc.parking.external;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.common.HttpClients;
import com.pnc.common.JsonUtil;
import com.pnc.config.PncProperties;

/**
 * 한국교통안전공단 주차정보 제공 API (apis.data.go.kr/B553881/Parking_v1)
 * - PrkSttusInfo   : 주차장 시설정보 (관리ID, 이름, 위경도, 총 구획수)
 * - PrkRealtimeInfo: 실시간 잔여면 (관리ID 기준)
 */
@Component
public class KotsaParkingClient {

    private static final Logger log = LoggerFactory.getLogger(KotsaParkingClient.class);

    private final RestClient restClient = HttpClients.create(5000, 20000);
    private final PncProperties props;
    private final ObjectMapper objectMapper;

    /** 실시간 정보 캐시 (centerId -> 정보) */
    private volatile Map<String, Realtime> realtimeCache = Map.of();
    private volatile Instant realtimeFetchedAt = Instant.EPOCH;

    /** 갱신은 백그라운드 스레드 1개에서만 (요청 스레드는 기다리지 않고 현재 캐시를 사용) */
    private final AtomicBoolean refreshing = new AtomicBoolean(false);
    private final ExecutorService refresher = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kotsa-realtime-refresh");
        t.setDaemon(true);
        return t;
    });

    public KotsaParkingClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public record Facility(String centerId, String name, String address, double lat, double lng, int totalSpaces) {
    }

    public record Realtime(String centerId, int totalSpaces, int availableSpaces, Instant fetchedAt) {
    }

    public record FacilityPage(List<Facility> items, int totalCount) {
    }

    public record ApiCheck(boolean ok, String message, int totalCount, long elapsedMs) {
    }

    public FacilityPage fetchFacilities(String sidoCd, int pageNo, int numOfRows) {
        JsonNode root = call(props.getKotsa().getFacilityPath(), sidoCd, pageNo, numOfRows);
        List<Facility> list = new ArrayList<>();
        for (JsonNode n : JsonUtil.findArray(root, "PrkSttusInfo")) {
            String id = JsonUtil.text(n, "prk_center_id");
            Double lat = JsonUtil.doubleVal(n, "prk_plce_entrc_la");
            Double lng = JsonUtil.doubleVal(n, "prk_plce_entrc_lo");
            if (id == null || lat == null || lng == null || lat == 0 || lng == 0) continue;
            list.add(new Facility(id, JsonUtil.text(n, "prk_plce_nm"), JsonUtil.text(n, "prk_plce_adres"),
                lat, lng, JsonUtil.intVal(n, 0, "prk_cmprt_co")));
        }
        return new FacilityPage(list, JsonUtil.intVal(root, list.size(), "totalCount"));
    }

    /**
     * 실시간 잔여면 조회 (캐시 사용, 없으면 empty).
     * 캐시가 오래되면 백그라운드에서 갱신을 시작하고, 이번 요청은 기존 캐시로 바로 응답한다.
     */
    public Optional<Realtime> realtime(String centerId) {
        if (centerId == null || !isConfigured()) return Optional.empty();
        triggerRefreshIfStale();
        return Optional.ofNullable(realtimeCache.get(centerId));
    }

    /** application.yml 의 pnc.kotsa.base-url 이 비어있거나 'disabled'면 호출 생략 */
    public boolean isConfigured() {
        String key = props.getPublicData().getServiceKey();
        String baseUrl = props.getKotsa().getBaseUrl();
        return key != null && !key.isBlank()
            && baseUrl != null && !baseUrl.isBlank()
            && !"disabled".equalsIgnoreCase(baseUrl.trim());
    }

    /** 실시간 잔여면 API 연결 확인 (시설정보 1건 요청). 실패해도 앱은 내부 예약 현황으로 동작 */
    public ApiCheck check(String sidoCd) {
        if (!isConfigured()) {
            return new ApiCheck(false, "KOTSA API가 비활성화되었거나 serviceKey/baseUrl이 비어 있습니다.", 0, 0);
        }
        long t0 = System.currentTimeMillis();
        try {
            FacilityPage p = fetchFacilities(sidoCd, 1, 1);
            return new ApiCheck(true, "정상 응답", p.totalCount(), System.currentTimeMillis() - t0);
        } catch (BusinessException e) {
            String m = e.getMessage();
            if (m != null && m.contains("NO_OPENAPI_SERVICE_ERROR")) {
                m = "KOTSA EndPoint URL(pnc.kotsa.base-url)이 잘못되었거나 폐기된 서비스 경로입니다. "
                    + "공공데이터포털 명세서의 최신 EndPoint로 수정하세요.";
            } else if (m != null && (m.contains("401") || m.contains("403") || m.contains("Unauthorized") || m.contains("Forbidden")
                || m.contains("SERVICE_KEY") || m.contains("NOT_REGISTERED"))) {
                m = "이 키로 '한국교통안전공단_전국 주차정보 제공' API 활용승인이 안 되어 있습니다. 원문: " + m;
            }
            return new ApiCheck(false, m, 0, System.currentTimeMillis() - t0);
        }
    }

    private void triggerRefreshIfStale() {
        long ttl = props.getKotsa().getRealtimeCacheSeconds();
        if (realtimeFetchedAt.plusSeconds(ttl).isAfter(Instant.now())) return;
        if (!refreshing.compareAndSet(false, true)) return;
        try {
            refresher.execute(() -> {
                try {
                    refreshRealtime();
                } finally {
                    refreshing.set(false);
                }
            });
        } catch (Exception e) {
            refreshing.set(false);
            log.warn("KOTSA 실시간 갱신 작업을 시작하지 못했습니다: {}", e.getMessage());
        }
    }

    private void refreshRealtime() {
        Map<String, Realtime> map = new HashMap<>();
        Instant now = Instant.now();
        try {
            for (int page = 1; page <= 10; page++) {
                JsonNode root = call(props.getKotsa().getRealtimePath(), null, page, 1000);
                List<JsonNode> items = JsonUtil.findArray(root, "PrkRealtimeInfo");
                for (JsonNode n : items) {
                    String id = JsonUtil.text(n, "prk_center_id");
                    if (id == null) continue;
                    int total = JsonUtil.intVal(n, -1, "pkfc_ParkingLots_total", "prk_cmprt_co");
                    int avail = JsonUtil.intVal(n, -1, "pkfc_Available_ParkingLots_total", "pkfc_available_parkinglots_total");
                    if (avail < 0) continue;
                    map.put(id, new Realtime(id, total, avail, now));
                }
                int totalCount = JsonUtil.intVal(root, 0, "totalCount");
                if (items.size() < 1000 || page * 1000 >= totalCount) break;
            }
            realtimeCache = map;
        } catch (Exception e) {
            log.warn("KOTSA 실시간 주차정보 조회 실패 - 내부 예약 현황으로 대체합니다: {}", e.getMessage());
        } finally {
            realtimeFetchedAt = Instant.now();
        }
    }

    @jakarta.annotation.PreDestroy
    void shutdown() {
        refresher.shutdownNow();
    }

    private JsonNode call(String path, String sidoCd, int pageNo, int numOfRows) {
        String baseUrl = props.getKotsa().getBaseUrl();
        String normalizedKey = PublicParkingDataClient.normalizeKey(props.getPublicData().getServiceKey());

        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(baseUrl + path)
            .queryParam("serviceKey", normalizedKey)
            .queryParam("pageNo", pageNo)
            .queryParam("numOfRows", numOfRows)
            .queryParam("format", 2);
        if (sidoCd != null && !sidoCd.isBlank()) {
            b.queryParam("sidoCd", sidoCd);
        }

        URI uri = b.build().encode(StandardCharsets.UTF_8).toUri();
        log.debug("KOTSA API 요청 URI: {}", uri);

        String body;
        try {
            byte[] bytes = restClient.get().uri(uri).retrieve().body(byte[].class);
            body = bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "한국교통안전공단 API 호출 실패: " + e.getMessage());
        }

        if (!body.startsWith("{")) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR,
                "한국교통안전공단 API 오류 응답: " + (body.length() > 300 ? body.substring(0, 300) : body));
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "한국교통안전공단 응답 파싱 실패");
        }
    }
}
