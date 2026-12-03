package com.pnc.parking.external;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.common.HttpClients;
import com.pnc.common.JsonUtil;
import com.pnc.config.PncProperties;

/**
 * 네이버 검색 API - 지역 검색 (장소 이름 -> 좌표).
 * 기본: NAVER API HUB (naverapihub.apigw.ntruss.com/search/v1/local, 헤더 X-NCP-APIGW-API-KEY-ID / X-NCP-APIGW-API-KEY).
 * local-url 이 openapi.naver.com 이면 예전 개발자센터 방식 헤더(X-Naver-Client-Id / X-Naver-Client-Secret)로 보냅니다.
 * Geocoding 은 주소만 좌표로 바꿔 주므로 "서울시청", "경복궁", "대구 반월당" 같은 장소 이름은 이 API 로 찾습니다.
 * 키(pnc.naver-search.client-id/secret)가 없거나 실패해도 예외 없이 빈 목록을 돌려줍니다.
 */
@Component
public class NaverLocalSearchClient {

    private static final Logger log = LoggerFactory.getLogger(NaverLocalSearchClient.class);

    private final RestClient restClient = HttpClients.create(3000, 5000);
    private final PncProperties props;
    private final ObjectMapper objectMapper;

    public NaverLocalSearchClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    /** 검색된 장소 한 곳 */
    public record PlaceHit(String title, String category, String address, String roadAddress, double lat, double lng) {
    }

    public boolean isConfigured() {
        return props.getNaverSearch().isConfigured();
    }

    private volatile boolean warnedMissingKey = false;

    public List<PlaceHit> search(String query) {
        if (query == null || query.isBlank()) return List.of();
        if (!isConfigured()) {
            if (!warnedMissingKey) {
                warnedMissingKey = true;
                log.warn("[장소 검색] pnc-secret.yml 의 pnc.naver-search.client-id / client-secret 이 비어 있어 "
                        + "장소 이름(서울시청 등) 검색을 건너뜁니다. NAVER API HUB 에서 키를 발급받아 넣고 서버를 다시 시작하세요.");
            }
            return List.of();
        }
        String url = props.getNaverSearch().getLocalUrl();
        boolean legacy = url.contains("openapi.naver.com");
        try {
            UriComponentsBuilder b = UriComponentsBuilder.fromUriString(url)
                    .queryParam("query", query.trim())
                    .queryParam("display", 5);
            if (!legacy) b.queryParam("format", "json");
            URI uri = b.build().encode(StandardCharsets.UTF_8).toUri();
            byte[] bytes = restClient.get().uri(uri)
                    .header(legacy ? "X-Naver-Client-Id" : "X-NCP-APIGW-API-KEY-ID", props.getNaverSearch().getClientId().trim())
                    .header(legacy ? "X-Naver-Client-Secret" : "X-NCP-APIGW-API-KEY", props.getNaverSearch().getClientSecret().trim())
                    .header("Accept", "application/json")
                    .retrieve()
                    .body(byte[].class);
            if (bytes == null) return List.of();
            return parse(objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8)));
        } catch (Exception e) {
            log.warn("네이버 지역 검색 실패 ({}): {} - 401/403 이면 키가 NAVER API HUB 의 '검색 > 지역' Application 키인지 확인하세요.",
                    query, e.getMessage());
            return List.of();
        }
    }

    /** 응답 JSON -> 장소 목록 (좌표가 한국 범위를 벗어나는 항목은 버림) */
    public static List<PlaceHit> parse(JsonNode root) {
        List<PlaceHit> out = new ArrayList<>();
        for (JsonNode it : JsonUtil.asList(root.path("items"))) {
            Double lng = coord(JsonUtil.text(it, "mapx"));
            Double lat = coord(JsonUtil.text(it, "mapy"));
            if (lat == null || lng == null || lat < 33 || lat > 39 || lng < 124 || lng > 132) continue;
            out.add(new PlaceHit(clean(JsonUtil.text(it, "title")), clean(JsonUtil.text(it, "category")),
                    clean(JsonUtil.text(it, "address")), clean(JsonUtil.text(it, "roadAddress")), lat, lng));
        }
        return out;
    }

    /** mapx/mapy: WGS84 경위도. 정수로 오면 1천만을 곱한 값(1269780493 -> 126.9780493) */
    static Double coord(String v) {
        if (v == null || v.isBlank()) return null;
        try {
            double d = Double.parseDouble(v.trim());
            if (Math.abs(d) > 1000) d = d / 10_000_000d;
            return d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 제목의 <b> 강조 태그와 HTML 엔티티 제거 */
    static String clean(String s) {
        if (s == null) return "";
        return s.replaceAll("<[^>]+>", "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .trim();
    }
}
