package com.pnc.parking.external;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.common.HttpClients;
import com.pnc.config.PncProperties;

/**
 * Gemini Function Calling 으로 자연어 검색 문장을 검색 파라미터(JSON)로 변환합니다.
 * POST {baseUrl}/v1beta/models/{model}:generateContent  (헤더 x-goog-api-key)
 * - 지정 모델이 404/폐기면 fallback-model 로 1회 재시도
 * - 그래도 실패하면 Optional.empty() -> 호출부에서 규칙 기반 파서로 대체
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    public static final String FUNCTION_NAME = "search_parking_lots";

    private final PncProperties props;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GeminiClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        int timeout = Math.max(3000, props.getGemini().getTimeoutMs());
        this.restClient = HttpClients.create(5000, timeout);
    }

    /** 함수 호출 결과 (args JSON + 사용 모델명) */
    public record FunctionCallResult(JsonNode args, String model) {
    }

    public boolean isConfigured() {
        String key = props.getGemini().getApiKey();
        return key != null && !key.isBlank();
    }

    public Optional<FunctionCallResult> extractSearchParams(String userQuery) {
        if (!isConfigured() || userQuery == null || userQuery.isBlank()) return Optional.empty();
        String primary = props.getGemini().getModel();
        try {
            return call(primary, userQuery);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            log.warn("Gemini({}) 호출 실패 HTTP {}: {}", primary, status, shorten(e.getResponseBodyAsString()));
            String fallback = props.getGemini().getFallbackModel();
            if ((status == 404 || status == 400) && fallback != null && !fallback.isBlank() && !fallback.equals(primary)) {
                try {
                    return call(fallback, userQuery);
                } catch (Exception e2) {
                    log.warn("Gemini fallback({}) 호출 실패: {}", fallback, e2.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Gemini 호출 실패: {}", e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<FunctionCallResult> call(String model, String userQuery) throws Exception {
        String url = props.getGemini().getBaseUrl() + "/v1beta/models/" + model + ":generateContent";
        String requestJson = objectMapper.writeValueAsString(buildRequest(userQuery));
        byte[] bytes = restClient.post()
                .uri(url)
                .header("x-goog-api-key", props.getGemini().getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestJson.getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .body(byte[].class);
        if (bytes == null) return Optional.empty();
        JsonNode root = objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
        for (JsonNode part : root.path("candidates").path(0).path("content").path("parts")) {
            JsonNode fc = part.get("functionCall");
            if (fc != null && FUNCTION_NAME.equals(fc.path("name").asText())) {
                return Optional.of(new FunctionCallResult(fc.path("args"), model));
            }
        }
        log.info("Gemini 응답에 functionCall 이 없습니다: {}", shorten(root.toString()));
        return Optional.empty();
    }

    private Map<String, Object> buildRequest(String userQuery) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("keywords", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "문장의 핵심 키워드를 문장 순서대로. 조사·'주변'·'근처'·'찾아줘' 같은 말은 뺄 것. "
                        + "예: '용산역 주변에 저렴한 주차장' -> [\"용산역\", \"저렴한\", \"주차장\"]"));
        properties.put("location_keyword", Map.of("type", "string",
                "description", "검색 기준 위치. 역/건물/관공서/관광지/상호/동네/주소를 사용자가 쓴 그대로 (예: 용산역, 서울시청, 경복궁, 대구 반월당, 세종대로 110). "
                        + "앞에 붙은 지역명은 함께 넣고, '에서/근처/주변' 같은 말과 조건 단어는 빼라. "
                        + "위치 언급이 없거나 '근처','여기','내 주변'만 있으면 비워둘 것"));
        properties.put("use_current_location", Map.of("type", "boolean",
                "description", "사용자가 '내 주변','여기','현재 위치' 등 현재 위치 기준 검색을 원하면 true"));
        properties.put("name_keyword", Map.of("type", "string",
                "description", "주차장 이름이나 운영사에 꼭 들어가야 하는 말 (예: '하이파킹', '카카오T', '롯데'). "
                        + "기준 위치(location_keyword)와 같은 말은 넣지 말고, 특정 주차장 이름을 말하지 않았으면 생략"));
        properties.put("car_type", Map.of("type", "string",
                "enum", List.of("GENERAL", "COMPACT", "SMALL", "MIDSIZE", "LARGE", "SUV", "EV", "VAN", "ETC"),
                "description", "운전자의 차종. 경차=COMPACT, 소형차=SMALL, 중형차=MIDSIZE, 대형차/큰 차=LARGE, SUV=SUV, "
                        + "전기차/친환경차=EV, 승합차=VAN, 언급 없으면 GENERAL. '대형마트'처럼 차가 아닌 말은 차종이 아님"));
        properties.put("category", Map.of("type", "string", "enum", List.of("PUBLIC", "PRIVATE", "ANY"),
                "description", "공영 주차장만=PUBLIC, 민영/민간/사설 주차장만=PRIVATE, 언급 없으면 ANY. "
                        + "'공영 말고/공영 제외' -> PRIVATE, '민영 빼고' -> PUBLIC"));
        properties.put("fee_type", Map.of("type", "string", "enum", List.of("FREE", "PAID", "ANY"),
                "description", "무료/공짜 주차장만=FREE, '유료' 또는 '무료 제외/무료 말고/무료 아닌'=PAID, 언급 없으면 ANY"));
        properties.put("lot_type", Map.of("type", "string", "enum", List.of("노상", "노외", "부설", "ANY"),
                "description", "노상(길가)/노외/부설(건물 부설) 주차장을 지정했을 때만. 언급 없으면 ANY"));
        properties.put("max_hourly_fee", Map.of("type", "integer",
                "description", "1시간 요금 상한(원). '3천원 이하' -> 3000. 언급 없으면 생략 ('저렴한'만 있으면 생략)"));
        properties.put("sort_by", Map.of("type", "string", "enum", List.of("PRICE", "DISTANCE", "SPACES", "NONE"),
                "description", "결과를 어떤 순서로 원하는지: '저렴한/싼/가성비'=PRICE, '가까운/가장 가까운/걸어서'=DISTANCE, "
                        + "'자리 많은/여유 있는'=SPACES, 언급 없으면 NONE. '비싼 곳 말고'는 PRICE"));
        properties.put("open_24h", Map.of("type", "boolean",
                "description", "'24시간', '심야', '밤새' 등 24시간 운영 주차장을 원하면 true"));
        properties.put("reservable_only", Map.of("type", "boolean",
                "description", "'예약 가능한', '자리 여유 있는', '빈자리 많은' 처럼 예약할 자리가 있는 곳을 원하면 true"));

        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);

        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", FUNCTION_NAME);
        function.put("description", "사용자의 자연어 요청에서 핵심 키워드와 주차장 검색 조건을 추출해 지도 검색을 실행한다.");
        function.put("parameters", parameters);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text",
                "너는 한국 주차장 예약 서비스 PNC 의 검색 도우미다. 사용자의 문장에서 핵심 키워드를 뽑고, "
                        + "그 키워드를 검색 조건으로 바꿔 반드시 " + FUNCTION_NAME + " 함수를 호출하라. "
                        + "검색은 서버가 (1) 키워드 조건에 맞는 주차장 -> (2) 기준 위치 반경 1km -> (3) 사용자가 고른 정렬(기본은 sort_by 로 정한 AI 추천순) 으로 진행한다. "
                        + "'제외/빼고/말고/아닌' 같은 부정 표현은 반대 조건으로 해석하라 (예: '무료 제외' -> fee_type PAID). "
                        + "문장에 없는 조건은 지어내지 말고 생략하라."))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userQuery)))));
        body.put("tools", List.of(Map.of("functionDeclarations", List.of(function))));
        body.put("toolConfig", Map.of("functionCallingConfig",
                Map.of("mode", "ANY", "allowedFunctionNames", List.of(FUNCTION_NAME))));
        return body;
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 400 ? s.substring(0, 400) + "..." : s;
    }
}
