package com.pnc.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.common.ApiResponse;
import com.pnc.config.PncProperties;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.parking.external.KotsaParkingClient;
import com.pnc.parking.external.PublicParkingDataClient;

/**
 * 공공데이터 연결 상태 확인 (화면: /data-check.html)
 * - GET  /parking/data-status?check=true : DB 건수, 마지막 동기화, 진행 상황 + (check=true 면) API 실제 호출 결과
 * - POST /admin/sync/parking/start       : 백그라운드로 다시 받기 (로그인 필요)
 */
@RestController
public class DataStatusController {

    private static final long CHECK_CACHE_MS = 60_000;

    private final ParkingDataSyncService syncService;
    private final PublicParkingDataClient publicClient;
    private final KotsaParkingClient kotsaClient;
    private final ParkingLotRepository lotRepository;
    private final PncProperties props;

    /** API 확인 결과는 1분간 재사용 (새로고침을 반복해도 외부 API 를 계속 부르지 않게) */
    private volatile Map<String, Object> cachedCheck;
    private volatile long cachedAt;

    public DataStatusController(ParkingDataSyncService syncService, PublicParkingDataClient publicClient,
                                KotsaParkingClient kotsaClient, ParkingLotRepository lotRepository, PncProperties props) {
        this.syncService = syncService;
        this.publicClient = publicClient;
        this.kotsaClient = kotsaClient;
        this.lotRepository = lotRepository;
        this.props = props;
    }

    @GetMapping("/parking/data-status")
    public ApiResponse<Map<String, Object>> status(@RequestParam(defaultValue = "false") boolean check) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("keyConfigured", publicClient.isConfigured());
        m.put("syncOnStartup", props.getPublicData().isSyncOnStartup());

        Map<String, Object> db = new LinkedHashMap<>();
        db.put("publicData", lotRepository.countBySource(ParkingDataSyncService.SOURCE_PUBLIC));
        db.put("total", lotRepository.count());
        m.put("db", db);

        m.put("progress", syncService.progress());
        m.put("lastSync", syncService.lastSync().map(DataStatusController::logMap).orElse(null));
        m.put("lastCompletedSync", syncService.lastCompletedSync().map(DataStatusController::logMap).orElse(null));

        if (check) {
            long now = System.currentTimeMillis();
            Map<String, Object> c = cachedCheck;
            if (c == null || now - cachedAt > CHECK_CACHE_MS) {
                c = new LinkedHashMap<>();
                c.put("standard", publicClient.check());
                c.put("kotsa", kotsaClient.check(props.getKotsa().getDefaultSidoCd()));
                c.put("checkedAt", Instant.now().toString());
                cachedCheck = c;
                cachedAt = now;
            }
            m.put("apiCheck", c);
        }
        return ApiResponse.ok(m);
    }

    @PostMapping("/admin/sync/parking/start")
    public ApiResponse<Map<String, Object>> start(@RequestParam(defaultValue = "0") int maxPages) {
        if (syncService.progress().running()) {
            return ApiResponse.ok(Map.of("started", false, "message", "이미 동기화가 진행 중입니다."));
        }
        int pages = maxPages > 0 ? Math.min(100, maxPages) : props.getPublicData().getSyncMaxPages();
        syncService.syncStandardDataAsync(pages);
        return ApiResponse.ok(Map.of("started", true, "message", "공공데이터를 백그라운드에서 받기 시작했습니다."));
    }

    private static Map<String, Object> logMap(DataSyncLog l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("startedAt", l.getStartedAt());
        m.put("finishedAt", l.getFinishedAt());
        m.put("completed", l.isCompleted());
        m.put("totalCount", l.getTotalCount());
        m.put("fetched", l.getFetched());
        m.put("inserted", l.getInserted());
        m.put("updated", l.getUpdated());
        m.put("skipped", l.getSkipped());
        m.put("failedPages", l.getFailedPages());
        m.put("error", l.getErrorMessage());
        return m;
    }
}
