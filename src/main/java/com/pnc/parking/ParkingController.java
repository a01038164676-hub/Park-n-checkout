package com.pnc.parking;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.pnc.common.ApiResponse;
import com.pnc.parking.ParkingDtos.AiSearchRequest;
import com.pnc.parking.ParkingDtos.AiSearchResult;
import com.pnc.parking.ParkingDtos.LotDetail;
import com.pnc.parking.ParkingDtos.LotStatus;
import com.pnc.parking.ParkingDtos.LotSummary;
import com.pnc.parking.ParkingDtos.SearchResult;

import jakarta.validation.Valid;

/** 담당: 김상윤 - 검색 */
@RestController
@RequestMapping("/parking")
public class ParkingController {

    private final ParkingService parkingService;
    private final AiSearchService aiSearchService;

    public ParkingController(ParkingService parkingService, AiSearchService aiSearchService) {
        this.parkingService = parkingService;
        this.aiSearchService = aiSearchService;
    }

    /** 지도 드래그 영역 주차장 조회 (화면 남서/북동 좌표) */
    @GetMapping("/map")
    public ApiResponse<List<LotSummary>> map(@RequestParam double swLat, @RequestParam double swLng,
                                             @RequestParam double neLat, @RequestParam double neLng,
                                             @RequestParam(required = false)
                                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(parkingService.mapLots(swLat, swLng, neLat, neLng, date));
    }

    /** 검색창: 지역·건물·장소 또는 주차장 이름 */
    @GetMapping("/search")
    public ApiResponse<SearchResult> search(@RequestParam String keyword,
                                            @RequestParam(required = false)
                                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                            /* 지금 보고 있는 지도 가운데 (선택) - 같은 이름 장소가 여러 곳일 때 가까운 곳 */
                                            @RequestParam(required = false) Double lat,
                                            @RequestParam(required = false) Double lng) {
        return ApiResponse.ok(parkingService.keywordSearch(keyword, date, lat, lng));
    }

    /** LLM 자연어 맞춤 주차장 검색 (Gemini Function Calling) */
    @PostMapping("/search/ai")
    public ApiResponse<AiSearchResult> aiSearch(@Valid @RequestBody AiSearchRequest req) {
        return ApiResponse.ok(aiSearchService.search(req));
    }

    /** 주차장 상세 및 요금 조회 (date 미지정 시 오늘) */
    @GetMapping("/{lotId}")
    public ApiResponse<LotDetail> detail(@PathVariable Long lotId,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(parkingService.detail(lotId, date));
    }

    /** 주차장 실시간 잔여면 조회 (한국교통안전공단 API, 미연동 주차장은 내부 예약현황) */
    @GetMapping("/{lotId}/status")
    public ApiResponse<LotStatus> status(@PathVariable Long lotId) {
        return ApiResponse.ok(parkingService.status(lotId));
    }
}
