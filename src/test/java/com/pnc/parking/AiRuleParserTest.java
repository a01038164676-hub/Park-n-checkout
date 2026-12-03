package com.pnc.parking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.parking.ParkingDtos.Center;
import com.pnc.parking.ParkingDtos.LotSummary;
import com.pnc.parking.ParkingDtos.SearchCriteria;

/** AI 검색: 1단계(키워드 조건) → 2단계(반경 1km) → 3단계(저렴한 순) 와 규칙 파서 검증 */
class AiRuleParserTest {

    private final AiSearchService service = new AiSearchService(null, null, null, null, null);

    // ------------------------------------------------------------ 1단계: 키워드 추출

    @Test
    void extractsCoreKeywordsLikeTheExample() {
        SearchCriteria c = service.ruleBasedParse("용산역 주변에 저렴한 주차장");
        assertThat(c.keywords()).containsExactly("용산역", "저렴한", "주차장");
        assertThat(c.locationKeyword()).isEqualTo("용산역");
        assertThat(c.sortBy()).isEqualTo("PRICE");
        assertThat(c.radiusMeters()).isEqualTo(1000);
    }

    @Test
    void parsesProposalExample() {
        SearchCriteria c = service.ruleBasedParse("강남역 근처 SUV 주차 가능한 저렴한 곳");
        assertThat(c.locationKeyword()).isEqualTo("강남역");
        assertThat(c.carType()).isEqualTo("SUV");
    }

    @Test
    void parsesFeeAndCategory() {
        SearchCriteria c = service.ruleBasedParse("서울대병원에서 걸어서 5분 거리 3천원 이하 공영주차장");
        assertThat(c.locationKeyword()).isEqualTo("서울대병원");
        assertThat(c.maxHourlyFee()).isEqualTo(3000);
        assertThat(c.category()).isEqualTo("PUBLIC");
        assertThat(c.radiusMeters()).isEqualTo(1000);   // 2단계 반경은 항상 1km
    }

    @Test
    void negationIsTheOppositeCondition() {
        assertThat(service.ruleBasedParse("강남역 무료 제외 주차장").feeType()).isEqualTo("PAID");
        assertThat(service.ruleBasedParse("강남역 무료는 빼고").feeType()).isEqualTo("PAID");
        assertThat(service.ruleBasedParse("강남역 무료가 아닌 곳").feeType()).isEqualTo("PAID");
        assertThat(service.ruleBasedParse("종로 무료 주차장").feeType()).isEqualTo("FREE");
        assertThat(service.ruleBasedParse("강남역 공영 말고").category()).isEqualTo("PRIVATE");
        assertThat(service.ruleBasedParse("강남역 공영주차장 제외").category()).isEqualTo("PRIVATE");
        assertThat(service.ruleBasedParse("강남역 민영 빼고").category()).isEqualTo("PUBLIC");
        assertThat(service.ruleBasedParse("강남역 무료 제외 주차장").locationKeyword()).isEqualTo("강남역");
    }

    @Test
    void privateLots() {
        assertThat(service.ruleBasedParse("홍대 민영 주차장").category()).isEqualTo("PRIVATE");
        assertThat(service.ruleBasedParse("홍대 민간 주차장").category()).isEqualTo("PRIVATE");
        assertThat(service.ruleBasedParse("홍대 주차장").category()).isEqualTo("ANY");
    }

    @Test
    void martIsNotACarType() {
        assertThat(service.ruleBasedParse("용산 대형마트 근처 주차장").carType()).isEqualTo("GENERAL");
        assertThat(service.ruleBasedParse("용산역 대형차 가능한 곳").carType()).isEqualTo("LARGE");
        assertThat(service.ruleBasedParse("용산역 큰 차 주차").carType()).isEqualTo("LARGE");
    }

    @Test
    void placeNamesAreNotCut() {
        assertThat(service.ruleBasedParse("을지로 저렴한 주차장").locationKeyword()).isEqualTo("을지로");
        assertThat(service.ruleBasedParse("종로 무료 주차장").locationKeyword()).isEqualTo("종로");
        assertThat(service.ruleBasedParse("강남역 24시간 주차장").locationKeyword()).isEqualTo("강남역");
        assertThat(service.ruleBasedParse("홍대 근처 빈자리 많은 곳").locationKeyword()).isEqualTo("홍대");
    }

    @Test
    void otherConditions() {
        assertThat(service.ruleBasedParse("코엑스 심야 저렴한 주차장").open24h()).isTrue();
        assertThat(service.ruleBasedParse("홍대 근처 빈자리 많은 곳").reservableOnly()).isTrue();
        assertThat(service.ruleBasedParse("시청 노상 주차장").lotType()).isEqualTo("노상");
        assertThat(service.ruleBasedParse("비싼 곳 말고 강남역").feeType()).isEqualTo("ANY");
    }

    @Test
    void currentLocationRequest() {
        SearchCriteria c = service.ruleBasedParse("내 주변 경차 주차");
        assertThat(c.useCurrentLocation()).isTrue();
        assertThat(c.locationKeyword()).isNull();
        assertThat(c.carType()).isEqualTo("COMPACT");
    }

    @Test
    void geminiValueWinsAndRuleOnlyFillsGaps() throws Exception {
        ObjectMapper om = new ObjectMapper();
        // Gemini 가 PAID 라고 했으면 문장에 '무료' 가 있어도 무료만으로 바뀌지 않음 (예전 OR 합치기 버그)
        SearchCriteria c = service.fromLlmArgs(om.readTree(
                "{\"keywords\":[\"강남역\",\"무료 제외\"],\"location_keyword\":\"강남역\",\"fee_type\":\"PAID\"}"),
                "강남역 무료 제외");
        assertThat(c.feeType()).isEqualTo("PAID");
        assertThat(c.keywords()).containsExactly("강남역", "무료 제외");
        // Gemini 가 비워 둔 값은 문장에서 채움
        SearchCriteria d = service.fromLlmArgs(om.readTree("{\"location_keyword\":\"용산역\"}"), "용산역 민영 저렴한 주차장");
        assertThat(d.category()).isEqualTo("PRIVATE");
        assertThat(d.keywords()).containsExactly("용산역", "민영", "저렴한", "주차장");
        assertThat(d.radiusMeters()).isEqualTo(1000);
    }

    // ------------------------------------------------------------ 1단계 조건 -> 쿼리

    @Test
    void stage1QueryHasEveryCondition() {
        SearchCriteria c = new SearchCriteria(List.of(), "용산역", false, "하이파킹", "LARGE", "PRIVATE", "PAID", "노외",
                3000, false, true, 1000, "PRICE");
        Map<String, Object> p = new HashMap<>();
        String jpql = AiSearchService.stage1Jpql(c, p);
        assertThat(jpql).contains("l.lotCategory like '%민영%'", "l.free = false", "l.baseHourlyFee <= :maxFee",
                "l.suvAllowed = true", "l.lotType like :lotType", "l.reservableSpaces > 0", "lower(l.name) like :nameKw");
        assertThat(p).containsEntry("maxFee", 3000).containsEntry("nameKw", "%하이파킹%");

        Map<String, Object> none = new HashMap<>();
        String plain = AiSearchService.stage1Jpql(service.ruleBasedParse("용산역 주변에 저렴한 주차장"), none);
        assertThat(plain).endsWith("where 1 = 1");
        assertThat(none).isEmpty();
    }

    // ------------------------------------------------------------ 2단계: 1단계 결과 중 1km

    @Test
    void stage2KeepsOnlyStage1LotsWithin1km() {
        Center c = new Center(37.5298, 126.9648, "용산역");
        List<AiSearchService.Stage1Row> rows = List.of(
                new AiSearchService.Stage1Row(1L, 37.5300, 126.9650, null),   // 약 30m
                new AiSearchService.Stage1Row(2L, 37.5370, 126.9648, null),   // 약 800m
                new AiSearchService.Stage1Row(3L, 37.5420, 126.9648, null));  // 약 1.35km
        assertThat(AiSearchService.stage2(rows, c).keySet()).containsExactly(1L, 2L);
    }

    // ------------------------------------------------------------ 3단계: 저렴한 순

    private static LotSummary lot(long id, int hourly, int daily, boolean free, int dist) {
        return new LotSummary(id, "L" + id, "", 37.5, 127.0, hourly, daily, free, "공영", true, 3, dist,
                "노외", 50, null, null, "PUBLIC_DATA");
    }

    @Test
    void stage3IsCheapestFirstThenNearest() {
        List<LotSummary> l = new ArrayList<>(List.of(
                lot(1, 3000, 0, false, 50),      // 가장 가깝지만 비쌈
                lot(2, 1200, 0, false, 600),
                lot(3, 0, 0, true, 900),         // 멀지만 무료
                lot(4, 0, 0, false, 120),        // 요금 정보 없음 -> 맨 뒤
                lot(5, 1200, 0, false, 260),     // 2번과 같은 요금, 더 가까움
                lot(6, 0, 10000, false, 100)));  // 하루 요금만 있음 -> 1시간 요금 있는 곳 뒤
        l.sort(AiSearchService.cheapestFirst());
        assertThat(l.stream().map(LotSummary::lotId).toList()).containsExactly(3L, 5L, 2L, 1L, 6L, 4L);
    }

    @Test
    void open24hDetection() {
        assertThat(AiSearchService.isOpen24h("평일 00:00~24:00 / 토 00:00~24:00")).isTrue();
        assertThat(AiSearchService.isOpen24h("평일 09:00~22:00")).isFalse();
        assertThat(AiSearchService.isOpen24h(null)).isFalse();
    }

    // ------------------------------------------------------------ 3단계: 사용자가 고르는 정렬

    private static List<Long> ids(List<LotSummary> l) {
        return l.stream().map(LotSummary::lotId).toList();
    }

    private static final List<LotSummary> SAMPLE = List.of(lot(1, 3000, 0, false, 50), lot(2, 1200, 0, false, 600),
            lot(3, 0, 0, true, 900), lot(4, 0, 0, false, 120), lot(5, 1200, 0, false, 260), lot(6, 0, 10000, false, 100));

    @Test
    void fourSortOrders() {
        assertThat(ids(AiSearchService.sorted(SAMPLE, "PRICE_ASC"))).containsExactly(3L, 5L, 2L, 1L, 6L, 4L);
        assertThat(ids(AiSearchService.sorted(SAMPLE, "DISTANCE"))).containsExactly(1L, 6L, 4L, 5L, 2L, 3L);
        assertThat(ids(AiSearchService.sorted(SAMPLE, "PRICE_DESC"))).containsExactly(1L, 5L, 2L, 6L, 3L, 4L);
        assertThat(ids(AiSearchService.aiOrder(SAMPLE, "PRICE"))).containsExactly(3L, 5L, 2L, 1L, 6L, 4L);
        assertThat(ids(AiSearchService.aiOrder(SAMPLE, "DISTANCE"))).containsExactly(1L, 6L, 4L, 5L, 2L, 3L);
        assertThat(ids(AiSearchService.aiOrder(SAMPLE, "BALANCED"))).hasSize(6).endsWith(4L);
        assertThat(AiSearchService.normalizeSort(null)).isEqualTo("AI");
        assertThat(AiSearchService.normalizeSort("distance")).isEqualTo("DISTANCE");
        assertThat(AiSearchService.sortLabel("AI", "PRICE")).isEqualTo("AI 추천순 (저렴한 순)");
    }

    @Test
    void aiRecommendationFollowsTheSentence() throws Exception {
        assertThat(AiSearchService.sortIntent("용산역 주변에 저렴한 주차장")).isEqualTo("PRICE");
        assertThat(AiSearchService.sortIntent("강남역에서 가장 가까운 주차장")).isEqualTo("DISTANCE");
        assertThat(AiSearchService.sortIntent("홍대 자리 많은 곳")).isEqualTo("SPACES");
        assertThat(AiSearchService.sortIntent("홍대 주차장")).isEqualTo("BALANCED");
        assertThat(AiSearchService.sortIntent("비싼 주차장")).isEqualTo("BALANCED");
        ObjectMapper om = new ObjectMapper();
        assertThat(service.fromLlmArgs(om.readTree("{\"sort_by\":\"NONE\"}"), "강남역 가까운 주차장").sortBy()).isEqualTo("DISTANCE");
        assertThat(service.fromLlmArgs(om.readTree("{\"sort_by\":\"PRICE\"}"), "강남역 가까운 주차장").sortBy()).isEqualTo("PRICE");
    }

    // ------------------------------------------------------------ 위치 키워드: 장소 이름만 깔끔하게

    @Test
    void locationIsTheFirstPlaceChunkOnly() {
        assertThat(service.ruleBasedParse("서울시청에서 제일 저렴한 곳").locationKeyword()).isEqualTo("서울시청");
        assertThat(service.ruleBasedParse("서울 시청에서 제일 저렴한곳").locationKeyword()).isEqualTo("서울 시청");
        assertThat(service.ruleBasedParse("대구 반월당 저렴한 곳").locationKeyword()).isEqualTo("대구 반월당");
        assertThat(service.ruleBasedParse("세종대로 110 근처").locationKeyword()).isEqualTo("세종대로 110");
        assertThat(service.ruleBasedParse("망원동 123-4 근처 주차장").locationKeyword()).isEqualTo("망원동 123-4");
        assertThat(service.ruleBasedParse("서울시청 근처에 대형차 가능하고 24시간 하는 공영 주차장 3천원 이하").locationKeyword())
                .isEqualTo("서울시청");
        assertThat(service.ruleBasedParse("비싼 곳 말고 강남역").locationKeyword()).isEqualTo("강남역");
        assertThat(service.ruleBasedParse("저렴한 주차장 강남역").locationKeyword()).isEqualTo("강남역");
    }
}
