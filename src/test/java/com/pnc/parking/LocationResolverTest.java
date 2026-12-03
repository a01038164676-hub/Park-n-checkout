package com.pnc.parking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.parking.external.NaverLocalSearchClient;
import com.pnc.parking.external.NaverLocalSearchClient.PlaceHit;

/** 지명 -> 좌표: 네이버 지역 검색 응답 읽기와 같은 이름 장소 고르기 */
class LocationResolverTest {

    @Test
    void parsesNaverLocalSearch() throws Exception {
        String json = "{\"items\":["
                + "{\"title\":\"<b>서울</b>특별시청\",\"address\":\"서울특별시 중구 태평로1가 31\",\"roadAddress\":\"서울특별시 중구 세종대로 110\","
                + "\"mapx\":\"1269783882\",\"mapy\":\"375666103\"},"
                + "{\"title\":\"좌표 이상\",\"mapx\":\"309950\",\"mapy\":\"552139\"},"
                + "{\"title\":\"A&amp;B\",\"mapx\":\"127.0276\",\"mapy\":\"37.4979\"}]}";
        List<PlaceHit> hits = NaverLocalSearchClient.parse(new ObjectMapper().readTree(json));
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).title()).isEqualTo("서울특별시청");
        assertThat(hits.get(0).lat()).isBetween(37.566, 37.567);
        assertThat(hits.get(0).lng()).isBetween(126.978, 126.979);
        assertThat(hits.get(1).title()).isEqualTo("A&B");
    }

    @Test
    void picksNearestToMapUnlessRegionIsGiven() {
        List<PlaceHit> hits = List.of(
                new PlaceHit("롯데월드 어드벤처", "", "서울특별시 송파구 잠실동", "", 37.511, 127.098),
                new PlaceHit("롯데월드 어드벤처 부산", "", "부산광역시 기장군", "", 35.196, 129.213));
        assertThat(LocationResolver.pick(hits, "롯데월드", 35.17, 129.07)).get()
                .extracting(PlaceHit::title).isEqualTo("롯데월드 어드벤처 부산");
        assertThat(LocationResolver.pick(hits, "롯데월드", null, null)).get()
                .extracting(PlaceHit::title).isEqualTo("롯데월드 어드벤처");
        assertThat(LocationResolver.pick(hits, "서울 롯데월드", 35.17, 129.07)).get()
                .extracting(PlaceHit::title).isEqualTo("롯데월드 어드벤처");
    }

    @Test
    void splitsRegionAndPlaceName() {
        assertThat(LocationResolver.regionTokens("대구 반월당")).containsExactly("대구");
        assertThat(LocationResolver.regionTokens("마포구 망원동")).containsExactly("마포구");
        assertThat(LocationResolver.regionTokens("서울시청")).isEmpty();
        assertThat(LocationResolver.mainToken("대구 반월당")).isEqualTo("반월당");
        assertThat(LocationResolver.normalize(" 고터 ")).isEqualTo("고속터미널");
        assertThat(LocationResolver.normalize("서울   시청")).isEqualTo("서울 시청");
    }
}
