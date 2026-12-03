package com.pnc.common;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.config.PncProperties;

@RestController
@RequestMapping("/common")
public class CommonController {

    private final CommonCodeRepository commonCodeRepository;
    private final PncProperties props;

    public CommonController(CommonCodeRepository commonCodeRepository, PncProperties props) {
        this.commonCodeRepository = commonCodeRepository;
        this.props = props;
    }

    public record CodeDto(String code, String name, int sortOrder) {
    }

    /** 공통 코드 조회: CAR_TYPE, PAY_TIMING, PAY_METHOD, RESERVATION_STATUS, PAYMENT_STATUS, PLACE_TYPE */
    @GetMapping("/code/{commTypCd}")
    public ApiResponse<List<CodeDto>> codes(@PathVariable String commTypCd) {
        List<CodeDto> list = commonCodeRepository
                .findByCommTypCdAndUseYnOrderBySortOrderAsc(commTypCd.toUpperCase(), "Y")
                .stream()
                .map(c -> new CodeDto(c.getCode(), c.getCodeName(), c.getSortOrder()))
                .toList();
        return ApiResponse.ok(list);
    }

    /** 프론트엔드에 필요한 '공개 가능한' 설정값만 내려줍니다 (시크릿 키는 절대 포함하지 않음) */
    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> publicConfig() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mapProvider", props.getMap().getProvider());
        m.put("graceMinutes", props.getReservation().getGraceMinutes());
        m.put("overtimeUnitMinutes", props.getReservation().getOvertimeUnitMinutes());
        m.put("overtimeUnitFee", props.getReservation().getOvertimeUnitFee());
        m.put("historyAfterHours", props.getReservation().getHistoryAfterHours());
        m.put("naverMapClientId", props.getNaver().getClientId());
        m.put("naverMapKeyParam", props.getNaver().getMapKeyParam());
        m.put("googleMapsKey", props.getGoogle().getMapsKey());
        m.put("carTypes", CarType.SELECTABLE.stream()
                .map(t -> Map.of("code", t.name(), "label", t.getLabel())).toList());
        m.put("tossClientKey", props.getToss().getClientKey());
        m.put("baseUrl", props.getBaseUrl());
        m.put("defaultCenter", Map.of("lat", 37.4979, "lng", 127.0276));
        m.put("aiEnabled", props.getGemini().getApiKey() != null && !props.getGemini().getApiKey().isBlank());
        m.put("showAiNote", props.getUi().isShowAiNote());
        return ApiResponse.ok(m);
    }
}
