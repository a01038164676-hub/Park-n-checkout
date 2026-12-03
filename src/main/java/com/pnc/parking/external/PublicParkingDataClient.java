package com.pnc.parking.external;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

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
 * 공공데이터포털 - 전국주차장정보표준데이터 OpenAPI
 * https://api.data.go.kr/openapi/tn_pubr_prkplce_info_api
 */
@Component
public class PublicParkingDataClient {

    private static final Logger log = LoggerFactory.getLogger(PublicParkingDataClient.class);

    private final RestClient restClient = HttpClients.create(10000, 60000);
    private final PncProperties props;
    private final ObjectMapper objectMapper;

    public PublicParkingDataClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public record PageResult(List<JsonNode> items, int totalCount) {
    }

    public boolean isConfigured() {
        String key = props.getPublicData().getServiceKey();
        return key != null && !key.isBlank();
    }

    /** 연결 확인 결과 (1건만 요청) */
    public record ApiCheck(boolean ok, String message, int totalCount, long elapsedMs) {
    }

    /** 키/주소/응답 형식이 맞는지 1건만 요청해서 확인 */
    public ApiCheck check() {
        if (!isConfigured()) {
            return new ApiCheck(false, "serviceKey 가 비어 있습니다 (pnc-secret.yml 의 pnc.public-data.service-key).", 0, 0);
        }
        long t0 = System.currentTimeMillis();
        try {
            PageResult r = fetchPage(1, 1);
            return new ApiCheck(true, "정상 응답", r.totalCount(), System.currentTimeMillis() - t0);
        } catch (BusinessException e) {
            return new ApiCheck(false, e.getMessage(), 0, System.currentTimeMillis() - t0);
        }
    }

    static String normalizeKey(String key) {
        String k = key == null ? "" : key.trim();
        if (k.contains("%")) {
            try {
                return URLDecoder.decode(k, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignore) {
                return k;
            }
        }
        return k;
    }

    public PageResult fetchPage(int pageNo, int numOfRows) {
        URI uri = UriComponentsBuilder.fromUriString(props.getPublicData().getParkingUrl().trim())
            .queryParam("serviceKey", normalizeKey(props.getPublicData().getServiceKey()))
            .queryParam("pageNo", pageNo)
            .queryParam("numOfRows", numOfRows)
            .queryParam("type", "json")
            .build()
            .encode()
            .toUri();
        String body;
        try {
            byte[] bytes = restClient.get().uri(uri).retrieve().body(byte[].class);
            body = bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "전국주차장정보표준데이터 호출 실패: " + describe(e));
        }
        String trimmed = body.trim();
        if (!trimmed.startsWith("{")) {
            log.warn("표준데이터 API 가 JSON 이 아닌 응답을 반환: {}", abbreviate(trimmed));
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "표준데이터 API 오류 응답: " + abbreviate(trimmed));
        }
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            // "response" 껍데기가 있는 경우와 바로 "header"/"body"가 오는 경우 모두 지원
            JsonNode container = root.has("response") ? root.path("response") : root;

            JsonNode header = container.path("header");
            String resultCode = JsonUtil.text(header, "resultCode");
            if (resultCode != null && !"00".equals(resultCode) && !"0".equals(resultCode)) {
                if ("03".equals(resultCode)) return new PageResult(List.of(), 0);
                throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR,
                    "표준데이터 API 오류: " + resultCode + " " + JsonUtil.text(header, "resultMsg"));
            }

            JsonNode bodyNode = container.path("body");
            int total = JsonUtil.intVal(bodyNode, 0, "totalCount");

            // items 가 바로 배열인 경우와 items.item 배열인 경우 모두 지원
            JsonNode itemsNode = bodyNode.path("items");
            JsonNode targetListNode = itemsNode.has("item") ? itemsNode.path("item") : itemsNode;

            return new PageResult(JsonUtil.asList(targetListNode), total);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "표준데이터 응답 파싱 실패: " + e.getMessage());
        }
    }

    static String describe(Exception e) {
        Throwable c = e;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String name = c.getClass().getSimpleName();
        String msg = String.valueOf(c.getMessage());
        if (name.contains("UnknownHost")) return "인터넷 연결 또는 DNS 문제로 " + msg + " 주소를 찾지 못했습니다.";
        if (name.contains("SocketTimeout") || msg.contains("timed out")) return "응답 시간 초과(60초). 잠시 후 다시 시도하세요.";
        if (name.contains("SSL") || name.contains("CertPath") || msg.contains("PKIX")) {
            return "보안 연결(SSL) 오류: 회사/학교 네트워크 보안 프로그램이 HTTPS 를 가로채는 경우입니다. " + msg;
        }
        if (name.contains("Connect")) return "서버에 연결하지 못했습니다(방화벽/프록시 확인): " + msg;
        return e.getMessage();
    }

    private static String abbreviate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
