package com.pnc.parking;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.pnc.common.GeoUtil;
import com.pnc.parking.ParkingDtos.Center;
import com.pnc.parking.external.NaverGeocodingClient;
import com.pnc.parking.external.NaverLocalSearchClient;
import com.pnc.parking.external.NaverLocalSearchClient.PlaceHit;

/**
 * 지명 -> 좌표. AI 검색과 키워드 검색이 함께 씁니다.
 *
 * 찾는 순서
 *  1. 미리 넣어 둔 장소 목록 (place 테이블: 강남역, 코엑스 …)  - 가장 빠름
 *  2. 네이버 지역 검색 (장소 이름: 서울시청, 경복궁, 대구 반월당 …)  - 키가 없으면 건너뜀
 *     (입력이 주소처럼 생겼으면 3번을 먼저)
 *  3. 네이버 Geocoding (주소: 세종대로 110 …)
 *  4. 공공데이터 주차장 이름 + 위도·경도 (이름에 그 말이 들어간 주차장의 좌표)
 *  5. 공공데이터 주차장 주소 + 위도·경도
 * 같은 이름이 여러 곳이면(롯데월드 서울/부산, 시청 …) 지금 보고 있는 지도와 가까운 곳을 고릅니다.
 */
@Service
public class LocationResolver {

    /** 어디서 찾았는지 */
    public record Resolved(Center center, String source) {
    }

    /** 시·도 이름 (주소에 들어 있는지로 같은 이름 장소를 거름) */
    private static final List<String> REGIONS = List.of("서울", "부산", "대구", "인천", "광주", "대전", "울산", "세종",
            "경기", "강원", "충북", "충남", "전북", "전남", "경북", "경남", "제주");
    /** 흔한 줄임말 */
    private static final Map<String, String> ALIASES = Map.of(
            "고터", "고속터미널",
            "강남고터", "고속터미널",
            "서울대입구", "서울대입구역",
            "인천공항", "인천국제공항");
    /** "세종대로 110", "망원동 123-4", "테헤란로 5길 12" 처럼 주소로 보이는 입력 */
    private static final Pattern ADDRESS_LIKE = Pattern.compile(".*(로|길|동|가|리)\\s*\\d+(-\\d+)?.*");

    private final PlaceRepository placeRepository;
    private final ParkingLotRepository lotRepository;
    private final NaverLocalSearchClient localSearch;
    private final NaverGeocodingClient geocoding;

    /** 장소 검색 결과를 잠깐 기억 (같은 검색을 반복할 때 API 호출 절약) */
    private final Map<String, CacheEntry> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> e) {
            return size() > 500;
        }
    };

    private record CacheEntry(Resolved value, long at) {
    }

    private static final long CACHE_MS = 6 * 60 * 60 * 1000L;

    public LocationResolver(PlaceRepository placeRepository, ParkingLotRepository lotRepository,
                            NaverLocalSearchClient localSearch, NaverGeocodingClient geocoding) {
        this.placeRepository = placeRepository;
        this.lotRepository = lotRepository;
        this.localSearch = localSearch;
        this.geocoding = geocoding;
    }

    /**
     * @param nearLat/nearLng 지금 보고 있는 지도 가운데 (없으면 null). 같은 이름이 여러 곳일 때 가까운 곳을 고름
     */
    public Optional<Resolved> resolve(String keyword, Double nearLat, Double nearLng) {
        if (keyword == null || keyword.isBlank()) return Optional.empty();
        String q = normalize(keyword);
        if (q.length() < 2) return Optional.empty();

        Optional<Place> place = findPlace(q);
        if (place.isPresent()) {
            Place p = place.get();
            return Optional.of(new Resolved(new Center(p.getLatitude(), p.getLongitude(), p.getName()), "PLACE"));
        }

        String key = q.replace(" ", "") + "|" + (nearLat == null ? "-" : Math.round(nearLat * 10) + "," + Math.round(nearLng * 10));
        Resolved cached = cached(key);
        if (cached != null) return Optional.of(cached);

        Optional<Resolved> found;
        if (ADDRESS_LIKE.matcher(q).matches()) {
            found = geocode(q).or(() -> search(q, nearLat, nearLng));
        } else {
            found = search(q, nearLat, nearLng).or(() -> geocode(q));
        }
        if (found.isEmpty()) found = fromLots(q, nearLat, nearLng);
        found.ifPresent(r -> remember(key, r));
        return found;
    }

    // ------------------------------------------------------------ 1. 미리 넣어 둔 장소

    /** 장소 목록에서 찾기 (띄어쓰기 무시) */
    public Optional<Place> findPlace(String keyword) {
        String q = normalize(keyword);
        Optional<Place> exact = placeRepository.findFirstByName(q);
        if (exact.isPresent()) return exact;
        String compact = q.replace(" ", "");
        exact = placeRepository.findFirstByName(compact);
        if (exact.isPresent()) return exact;
        List<Place> contains = placeRepository.findByNameContainingIgnoreCase(compact);
        if (!contains.isEmpty()) {
            return contains.stream().min(Comparator.comparingInt(p -> p.getName().length()));
        }
        // "서울시청역", "부산역앞" 처럼 장소 이름 앞뒤에 지역명이나 짧은 말만 붙은 경우.
        // "서울역사박물관" 이 "서울역" 으로 잘못 잡히지 않도록 남는 말이 짧을 때만 인정
        return placeRepository.findAll().stream()
                .filter(p -> compact.contains(p.getName()))
                .filter(p -> {
                    String rest = compact.replace(p.getName(), "");
                    return rest.length() <= 2 || REGIONS.contains(rest);
                })
                .max(Comparator.comparingInt(p -> p.getName().length()));
    }

    // ------------------------------------------------------------ 2. 네이버 지역 검색

    private Optional<Resolved> search(String q, Double nearLat, Double nearLng) {
        List<PlaceHit> hits = localSearch.search(q);
        if (hits.isEmpty() && q.contains(" ")) hits = localSearch.search(q.replace(" ", ""));
        return pick(hits, q, nearLat, nearLng)
                .map(h -> new Resolved(new Center(h.lat(), h.lng(), h.title().isBlank() ? q : h.title()), "SEARCH"));
    }

    /** 검색 결과 중 하나 고르기: 지역명이 있으면 그 지역 → 이름이 맞는 것 → 지도와 가까운 것 */
    static Optional<PlaceHit> pick(List<PlaceHit> hits, String q, Double nearLat, Double nearLng) {
        if (hits == null || hits.isEmpty()) return Optional.empty();
        List<String> regions = regionTokens(q);
        List<PlaceHit> c = hits;
        if (!regions.isEmpty()) {
            List<PlaceHit> inRegion = c.stream()
                    .filter(h -> regions.stream().allMatch(r -> (h.address() + " " + h.roadAddress()).contains(r)))
                    .toList();
            if (!inRegion.isEmpty()) c = inRegion;
        }
        String main = mainToken(q);
        List<PlaceHit> named = c.stream().filter(h -> h.title().replace(" ", "").contains(main)).toList();
        if (!named.isEmpty()) c = named;
        if (nearLat != null && nearLng != null && c.size() > 1 && regions.isEmpty()) {
            return c.stream().min(Comparator.comparingDouble(h -> GeoUtil.distanceMeters(nearLat, nearLng, h.lat(), h.lng())));
        }
        return Optional.of(c.get(0));
    }

    // ------------------------------------------------------------ 3. 주소

    private Optional<Resolved> geocode(String q) {
        return geocoding.geocode(q)
                .map(g -> new Resolved(new Center(g.lat(), g.lng(), g.address() == null ? q : g.address()), "GEOCODE"));
    }

    // ------------------------------------------------------------ 4·5. 공공데이터 주차장의 위도·경도

    private Optional<Resolved> fromLots(String q, Double nearLat, Double nearLng) {
        List<String> regions = regionTokens(q);
        String main = mainToken(q);
        if (main.length() < 2) return Optional.empty();
        List<ParkingLot> lots = new ArrayList<>(lotRepository.findByNameContainingIgnoreCase(main, PageRequest.of(0, 50)));
        String source = "LOT_NAME";
        if (lots.isEmpty()) {
            lots = new ArrayList<>(lotRepository.findByAddressContainingIgnoreCase(main, PageRequest.of(0, 50)));
            source = "LOT_ADDRESS";
        }
        if (!regions.isEmpty()) {
            lots.removeIf(l -> l.getAddress() == null || regions.stream().anyMatch(r -> !l.getAddress().contains(r)));
        }
        if (lots.isEmpty()) return Optional.empty();
        ParkingLot best = lots.get(0);
        if (nearLat != null && nearLng != null && regions.isEmpty()) {
            best = lots.stream()
                    .min(Comparator.comparingDouble(l -> GeoUtil.distanceMeters(nearLat, nearLng, l.getLatitude(), l.getLongitude())))
                    .orElse(best);
        }
        String label = "LOT_NAME".equals(source) ? best.getName() : q;
        return Optional.of(new Resolved(new Center(best.getLatitude(), best.getLongitude(), label), source));
    }

    // ------------------------------------------------------------ 도움 함수

    /** 앞뒤 공백·연속 공백 정리 + 줄임말 */
    static String normalize(String keyword) {
        String q = keyword.trim().replaceAll("\\s+", " ");
        String alias = ALIASES.get(q.replace(" ", ""));
        return alias != null ? alias : q;
    }

    /** "대구 반월당" -> [대구], "부천시 심곡동" -> [부천시] */
    static List<String> regionTokens(String q) {
        List<String> out = new ArrayList<>();
        String[] tokens = q.split(" ");
        if (tokens.length < 2) return out;
        for (int i = 0; i < tokens.length - 1; i++) {   // 마지막 말은 장소 이름으로 봄
            String t = tokens[i];
            if (REGIONS.contains(t) || (t.length() >= 2 && t.matches(".+(시|도|군|구)"))) out.add(t);
        }
        return out;
    }

    /** 지역명을 뺀 장소 이름 (띄어쓰기 없이) */
    static String mainToken(String q) {
        List<String> regions = regionTokens(q);
        StringBuilder sb = new StringBuilder();
        for (String t : q.split(" ")) if (!regions.contains(t)) sb.append(t);
        return sb.toString();
    }

    private synchronized Resolved cached(String key) {
        CacheEntry e = cache.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.at() > CACHE_MS) {
            cache.remove(key);
            return null;
        }
        return e.value();
    }

    private synchronized void remember(String key, Resolved r) {
        cache.put(key, new CacheEntry(r, System.currentTimeMillis()));
    }
}
