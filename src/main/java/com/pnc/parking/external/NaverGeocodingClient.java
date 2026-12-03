package com.pnc.parking.external;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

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
 * 네이버 클라우드 Maps - Geocoding (주소 -> 좌표).
 * NCP 콘솔의 Application 에서 'Geocoding' API 가 선택되어 있어야 합니다.
 * 실패해도 예외를 던지지 않고 Optional.empty() 를 반환합니다.
 */
@Component
public class NaverGeocodingClient {

    private static final Logger log = LoggerFactory.getLogger(NaverGeocodingClient.class);

    private final RestClient restClient = HttpClients.create(3000, 5000);
    private final PncProperties props;
    private final ObjectMapper objectMapper;

    public NaverGeocodingClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public record GeoPoint(double lat, double lng, String address) {
    }

    public Optional<GeoPoint> geocode(String query) {
        String id = props.getNaver().getClientId();
        String secret = props.getNaver().getClientSecret();
        if (query == null || query.isBlank() || id == null || id.isBlank() || secret == null || secret.isBlank()) {
            return Optional.empty();
        }
        try {
            URI uri = UriComponentsBuilder.fromUriString(props.getNaver().getGeocodeUrl())
                    .queryParam("query", query.trim())
                    .build()
                    .encode(StandardCharsets.UTF_8)
                    .toUri();
            byte[] bytes = restClient.get().uri(uri)
                    .header("x-ncp-apigw-api-key-id", id)
                    .header("x-ncp-apigw-api-key", secret)
                    .header("Accept", "application/json")
                    .retrieve()
                    .body(byte[].class);
            if (bytes == null) return Optional.empty();
            JsonNode root = objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
            List<JsonNode> addresses = JsonUtil.asList(root.path("addresses"));
            if (addresses.isEmpty()) return Optional.empty();
            JsonNode a = addresses.get(0);
            Double lng = JsonUtil.doubleVal(a, "x");
            Double lat = JsonUtil.doubleVal(a, "y");
            if (lat == null || lng == null) return Optional.empty();
            String addr = JsonUtil.text(a, "roadAddress", "jibunAddress");
            return Optional.of(new GeoPoint(lat, lng, addr));
        } catch (Exception e) {
            log.warn("네이버 Geocoding 실패 ({}): {}", query, e.getMessage());
            return Optional.empty();
        }
    }
}
