package com.pnc.admin;

import java.util.Map;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.common.ApiResponse;
import com.pnc.config.PncProperties;

/**
 * 공공데이터 수동 동기화 (로그인 필요). Postman 의 [관리] 폴더에서 호출하세요.
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final ParkingDataSyncService syncService;
    private final PncProperties props;

    public AdminController(ParkingDataSyncService syncService, PncProperties props) {
        this.syncService = syncService;
        this.props = props;
    }

    /** 전국주차장정보표준데이터 -> PARKING_LOT 적재 (페이지당 최대 1000건) */
    @PostMapping("/sync/parking")
    public ApiResponse<ParkingDataSyncService.SyncResult> syncParking(@RequestParam(defaultValue = "20") int maxPages) {
        return ApiResponse.ok(syncService.syncStandardData(Math.max(1, Math.min(100, maxPages))));
    }

    /** 한국교통안전공단 시설정보 -> 근접 주차장에 실시간 조회용 ID 연결 (sidoCd 예: 11 서울, 26 부산) */
    @PostMapping("/sync/kotsa")
    public ApiResponse<ParkingDataSyncService.SyncResult> syncKotsa(@RequestParam(required = false) String sidoCd,
                                                                   @RequestParam(defaultValue = "5") int maxPages) {
        String sido = sidoCd == null || sidoCd.isBlank() ? props.getKotsa().getDefaultSidoCd() : sidoCd;
        return ApiResponse.ok(syncService.syncKotsa(sido, Math.max(1, Math.min(50, maxPages))));
    }

    /** 장소 -> 연관주차장 재계산 */
    @PostMapping("/places/rebuild")
    public ApiResponse<Map<String, Integer>> rebuildPlaces() {
        return ApiResponse.ok(Map.of("placeLotCount", syncService.rebuildPlaceLinks()));
    }
}
