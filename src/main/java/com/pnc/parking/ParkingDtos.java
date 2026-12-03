package com.pnc.parking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 검색/주차장 API DTO 모음 */
public final class ParkingDtos {

    private ParkingDtos() {
    }

    /** 지도 마커/목록용 요약 */
    public record LotSummary(
            Long lotId,
            String name,
            String address,
            double lat,
            double lng,
            int hourlyFee,
            int dailyFee,
            boolean free,
            String lotCategory,
            boolean suvAllowed,
            int reservableSpaces,
            Integer distanceM,
            /* 아래는 검색 결과 목록(왼쪽 패널) 표시용 */
            String lotType,
            int totalSpaces,
            String operInfo,
            String phone,
            String source) {
    }

    public record FeeDto(LocalDate date, int hourlyFee, int dailyFee, boolean specialRate) {
    }

    public record LotDetail(
            Long lotId,
            String name,
            String address,
            double lat,
            double lng,
            String lotCategory,
            String lotType,
            int totalSpaces,
            int reservableSpaces,
            boolean free,
            boolean suvAllowed,
            String operInfo,
            String phone,
            String source,
            boolean realtimeLinked,
            FeeDto fee,
            List<FeeDto> upcomingFees,
            /** 초과 요금 기준: overtimeUnitMinutes 분마다 overtimeUnitFee 원 */
            int overtimeUnitMinutes,
            int overtimeUnitFee,
            /** PUBLIC_DATA = 공공데이터 추가요금, ESTIMATED = 정보가 없어 1시간 요금으로 환산, FREE = 무료 */
            String overtimeRuleSource) {
    }

    public record LotStatus(
            Long lotId,
            /** KOTSA_REALTIME 또는 INTERNAL */
            String source,
            int totalSpaces,
            Integer realtimeAvailable,
            int reservableSpaces,
            int reservedNow,
            int remainingReservableNow,
            LocalDateTime checkedAt) {
    }

    public record Center(double lat, double lng, String label) {
    }

    public record SearchResult(String keyword, String matchedBy, Center center, List<LotSummary> lots) {
    }

    public record AiSearchRequest(
            @NotBlank(message = "검색 문장을 입력하세요") @Size(max = 200) String query,
            Double lat,
            Double lng,
            /** 3단계 정렬: AI(AI 추천순, 기본) / DISTANCE(거리순) / PRICE_ASC(저렴한순) / PRICE_DESC(높은가격순) */
            String sort) {
        public AiSearchRequest(String query, Double lat, Double lng) {
            this(query, lat, lng, null);
        }
    }

    /**
     * AI 검색 조건 - 검색 문장에서 LLM(Gemini, 없으면 규칙 파서)이 뽑은 핵심 키워드와 조건.
     * 1단계는 이 조건에 맞는 주차장을 찾고, 2단계는 위치 키워드 기준 반경(1,000m) 안만 남기고, 3단계는 저렴한 순으로 보여 줍니다.
     */
    public record SearchCriteria(
            /** 문장에서 뽑은 핵심 키워드 (예: 용산역, 저렴한, 주차장) - 화면 표시용 */
            List<String> keywords,
            /** 기준 위치 (역·건물·동네). 2단계 반경의 중심 */
            String locationKeyword,
            boolean useCurrentLocation,
            /** 주차장 이름·운영사·주소에 들어가야 하는 말 (예: 하이파킹). 없으면 null */
            String nameKeyword,
            String carType,
            /** PUBLIC(공영) / PRIVATE(민영) / ANY */
            String category,
            /** FREE(무료만) / PAID(유료만, '무료 제외') / ANY */
            String feeType,
            /** 노상 / 노외 / 부설, 없으면 null */
            String lotType,
            Integer maxHourlyFee,
            /** 24시간 운영 주차장만 */
            boolean open24h,
            /** 앱 예약 가능 자리가 있는 주차장만 ('예약 가능', '자리 여유') */
            boolean reservableOnly,
            /** 2단계 반경(m) - 항상 1,000m */
            int radiusMeters,
            /** 문장에서 읽은 정렬 의도 (AI 추천순의 기준): PRICE(저렴한) / DISTANCE(가까운) / SPACES(자리 여유) / BALANCED(언급 없음 - 요금과 거리 함께) */
            String sortBy) {
    }

    /** 단계별 결과 수: 1단계 조건 일치 → 2단계 반경 안 → 3단계 화면에 보여 준 수 */
    public record StageCounts(int keywordMatched, int withinRadius, int shown) {
    }

    public record AiSearchResult(
            String query,
            /** GEMINI(모델명) 또는 RULE(규칙 기반 대체) */
            String engine,
            SearchCriteria criteria,
            Center center,
            List<LotSummary> lots,
            String message,
            /** 적용한 정렬 설명 (예: "AI 추천순 (저렴한 순)") */
            String orderLabel,
            StageCounts stages,
            /** 적용한 3단계 정렬: AI / DISTANCE / PRICE_ASC / PRICE_DESC */
            String sort,
            /** AI 추천순의 기준 설명 (예: "문장의 '저렴한' → 저렴한 순") */
            String aiBasis,
            /** AI 추천순으로 늘어놓은 lotId - 화면에서 정렬을 바꿨다가 AI 추천순으로 돌아올 때 사용 */
            List<Long> aiOrder) {
    }
}
