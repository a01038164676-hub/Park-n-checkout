package com.pnc.payment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.common.HttpClients;
import com.pnc.common.JsonUtil;
import com.pnc.config.PncProperties;

/**
 * 토스페이먼츠 자동결제(빌링) API - 테스트 키 기준
 * - 빌링키 발급 : POST /v1/billing/authorizations/issue
 * - 자동결제 승인: POST /v1/billing/{billingKey}
 * - 결제 취소   : POST /v1/payments/{paymentKey}/cancel
 * 인증: Basic base64(secretKey + ":")
 */
@Component
public class TossPaymentsClient {

    private static final Logger log = LoggerFactory.getLogger(TossPaymentsClient.class);

    private final RestClient restClient = HttpClients.create(5000, 30000);
    private final PncProperties props;
    private final ObjectMapper objectMapper;

    public TossPaymentsClient(PncProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public record BillingKeyResult(String billingKey, String customerKey, String cardCompany, String cardNumber) {
    }

    public record ChargeResult(boolean success, String paymentKey, String errorCode, String errorMessage) {
    }

    public record CancelResult(boolean success, String errorCode, String errorMessage) {
    }

    /** authKey(결제창 카드 등록 후 successUrl 로 전달됨) -> 빌링키 발급 */
    public BillingKeyResult issueBillingKey(String authKey, String customerKey) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authKey", authKey);
        body.put("customerKey", customerKey);
        try {
            JsonNode res = post("/v1/billing/authorizations/issue", body);
            String billingKey = JsonUtil.text(res, "billingKey");
            if (billingKey == null) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "빌링키 발급 응답에 billingKey 가 없습니다.");
            }
            String company = JsonUtil.text(res, "cardCompany");
            String number = JsonUtil.text(res, "cardNumber");
            JsonNode card = res.path("card");
            if (number == null) number = JsonUtil.text(card, "number");
            if (company == null) company = JsonUtil.text(card, "issuerCode");
            return new BillingKeyResult(billingKey, JsonUtil.text(res, "customerKey"), company, number);
        } catch (RestClientResponseException e) {
            String[] err = parseError(e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "카드 등록 실패: " + err[1] + " (" + err[0] + ")");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "토스페이먼츠 연결 실패: " + e.getMessage());
        }
    }

    /** 빌링키로 자동결제 승인. 실패해도 예외 대신 결과 객체로 반환 (결제 실패 사유 기록용) */
    public ChargeResult charge(String billingKey, String customerKey, int amount, String orderId, String orderName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customerKey", customerKey);
        body.put("amount", amount);
        body.put("orderId", orderId);
        body.put("orderName", orderName);
        try {
            JsonNode res = post("/v1/billing/" + billingKey, body);
            String status = JsonUtil.text(res, "status");
            String paymentKey = JsonUtil.text(res, "paymentKey");
            if ("DONE".equalsIgnoreCase(status) && paymentKey != null) {
                return new ChargeResult(true, paymentKey, null, null);
            }
            return new ChargeResult(false, paymentKey, "NOT_DONE", "결제 상태: " + status);
        } catch (RestClientResponseException e) {
            String[] err = parseError(e);
            log.warn("토스 자동결제 실패 orderId={} code={} msg={}", orderId, err[0], err[1]);
            return new ChargeResult(false, null, err[0], err[1]);
        } catch (Exception e) {
            log.warn("토스 자동결제 연결 실패 orderId={}: {}", orderId, e.getMessage());
            return new ChargeResult(false, null, "NETWORK_ERROR", "결제 서버 연결 실패: " + e.getMessage());
        }
    }

    public CancelResult cancel(String paymentKey, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cancelReason", reason);
        try {
            post("/v1/payments/" + paymentKey + "/cancel", body);
            return new CancelResult(true, null, null);
        } catch (RestClientResponseException e) {
            String[] err = parseError(e);
            // 이미 취소된 결제는 성공으로 간주
            if ("ALREADY_CANCELED_PAYMENT".equals(err[0])) return new CancelResult(true, null, null);
            return new CancelResult(false, err[0], err[1]);
        } catch (Exception e) {
            return new CancelResult(false, "NETWORK_ERROR", "결제 서버 연결 실패: " + e.getMessage());
        }
    }

    private JsonNode post(String path, Map<String, Object> body) throws Exception {
        String auth = Base64.getEncoder().encodeToString(
                (props.getToss().getSecretKey() + ":").getBytes(StandardCharsets.UTF_8));
        byte[] bytes = restClient.post()
                .uri(props.getToss().getApiUrl() + path)
                .header("Authorization", "Basic " + auth)
                .contentType(MediaType.APPLICATION_JSON)
                .body(objectMapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .body(byte[].class);
        if (bytes == null || bytes.length == 0) return objectMapper.createObjectNode();
        return objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
    }

    /** @return [code, message] */
    private String[] parseError(RestClientResponseException e) {
        try {
            JsonNode n = objectMapper.readTree(e.getResponseBodyAsString(StandardCharsets.UTF_8));
            String code = JsonUtil.text(n, "code");
            String msg = JsonUtil.text(n, "message");
            return new String[]{code == null ? String.valueOf(e.getStatusCode().value()) : code,
                    msg == null ? e.getStatusText() : msg};
        } catch (Exception ex) {
            return new String[]{String.valueOf(e.getStatusCode().value()), e.getStatusText()};
        }
    }
}
