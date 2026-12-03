package com.pnc.admin;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.common.GeoUtil;
import com.pnc.common.JsonUtil;
import com.pnc.config.PncProperties;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.parking.Place;
import com.pnc.parking.PlaceLot;
import com.pnc.parking.PlaceLotRepository;
import com.pnc.parking.PlaceRepository;
import com.pnc.parking.external.KotsaParkingClient;
import com.pnc.parking.external.PublicParkingDataClient;

/**
 * 공공데이터 -> DB 적재
 * 1) 전국주차장정보표준데이터 -> PARKING_LOT (위치, 요금, 운영시간)
 * 2) 한국교통안전공단 시설정보 -> 근접 주차장에 kotsa_center_id 연결 (실시간 잔여면 조회용)
 * 3) PLACE -> PLACE_LOT (장소 반경 1.5km 주차장, 거리순)
 */
@Service
public class ParkingDataSyncService {

    private static final Logger log = LoggerFactory.getLogger(ParkingDataSyncService.class);
    public static final String SOURCE_PUBLIC = "PUBLIC_DATA";
    private static final int PLACE_LINK_RADIUS_M = 1500;
    private static final int PLACE_LINK_MAX = 50;

    private final PublicParkingDataClient publicClient;
    private final KotsaParkingClient kotsaClient;
    private final ParkingLotRepository lotRepository;
    private final PlaceRepository placeRepository;
    private final PlaceLotRepository placeLotRepository;
    private final PncProperties props;
    private final TransactionTemplate tx;
    private final DataSyncLogRepository syncLogRepository;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public ParkingDataSyncService(PublicParkingDataClient publicClient, KotsaParkingClient kotsaClient,
                                  ParkingLotRepository lotRepository, PlaceRepository placeRepository,
                                  PlaceLotRepository placeLotRepository, PncProperties props,
                                  PlatformTransactionManager transactionManager,
                                  DataSyncLogRepository syncLogRepository) {
        this.syncLogRepository = syncLogRepository;
        this.publicClient = publicClient;
        this.kotsaClient = kotsaClient;
        this.lotRepository = lotRepository;
        this.placeRepository = placeRepository;
        this.placeLotRepository = placeLotRepository;
        this.props = props;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record SyncResult(String type, int pages, int fetched, int inserted, int updated, int skipped,
                             int totalCount, String error) {
    }

    /** 진행 상황 (상태 화면 표시용) */
    public record Progress(boolean running, int page, int fetched, int totalCount, LocalDateTime startedAt) {
    }

    private volatile int progressPage;
    private volatile int progressFetched;
    private volatile int progressTotal;
    private volatile LocalDateTime progressStartedAt;

    public Progress progress() {
        return new Progress(running.get(), progressPage, progressFetched, progressTotal, progressStartedAt);
    }

    public Optional<DataSyncLog> lastSync() {
        return syncLogRepository.findFirstBySyncTypeOrderByStartedAtDesc("STANDARD");
    }

    public Optional<DataSyncLog> lastCompletedSync() {
        return syncLogRepository.findFirstBySyncTypeAndCompletedTrueOrderByStartedAtDesc("STANDARD");
    }

    /**
     * 서버 시작 시 백그라운드 동기화.
     * "끝까지 성공한 기록"이 없거나 오래됐으면 받습니다. (예전: 공공데이터가 1건이라도 있으면 건너뜀
     * → 첫 동기화가 중간에 끊기면 나머지가 영원히 안 들어오던 문제)
     */
    @Async
    public void syncOnStartupAsync() {
        try {
            long existing = lotRepository.countBySource(SOURCE_PUBLIC);
            Optional<DataSyncLog> done = lastCompletedSync();
            int resyncDays = props.getPublicData().getResyncDays();
            if (done.isPresent()) {
                LocalDateTime at = done.get().getStartedAt();
                boolean fresh = resyncDays <= 0 || at.isAfter(LocalDateTime.now().minusDays(resyncDays));
                if (fresh) {
                    log.info("[동기화] 공공데이터 주차장 {}건 (마지막 전체 동기화 {}) - 시작 시 동기화를 건너뜁니다.", existing, at);
                    return;
                }
                log.info("[동기화] 마지막 전체 동기화가 {}일보다 오래되어 다시 받습니다.", resyncDays);
            } else if (existing > 0) {
                log.info("[동기화] 공공데이터 {}건이 있지만 끝까지 성공한 기록이 없어 이어서 받습니다(이미 있는 건은 갱신).", existing);
            }
            SyncResult r = syncStandardData(props.getPublicData().getSyncMaxPages());
            log.info("[동기화] 표준데이터 결과: {}", r);
            if (r.error() == null && kotsaClient.isConfigured()) {
                SyncResult k = syncKotsa(props.getKotsa().getDefaultSidoCd(), 5);
                log.info("[동기화] 한국교통안전공단 연결 결과: {}", k);
            }
        } catch (Exception e) {
            log.warn("[동기화] 시작 시 동기화 실패 (기존 데이터로 계속 동작): {}", e.toString());
        }
    }

    /** 관리자용: 백그라운드로 다시 받기 (바로 응답, 진행 상황은 상태 API 로 확인) */
    @Async
    public void syncStandardDataAsync(int maxPages) {
        try {
            SyncResult r = syncStandardData(maxPages);
            log.info("[동기화] 수동 동기화 결과: {}", r);
        } catch (Exception e) {
            log.warn("[동기화] 수동 동기화 실패: {}", e.toString());
        }
    }

    /** 전국주차장정보표준데이터 동기화 (페이지마다 최대 3번 재시도, 한 페이지가 실패해도 다음 페이지 계속) */
    public SyncResult syncStandardData(int maxPages) {
        if (!publicClient.isConfigured()) {
            return new SyncResult("STANDARD", 0, 0, 0, 0, 0, 0, "공공데이터 serviceKey 가 설정되지 않았습니다.");
        }
        if (!running.compareAndSet(false, true)) {
            return new SyncResult("STANDARD", 0, 0, 0, 0, 0, 0, "이미 동기화가 진행 중입니다.");
        }
        int pages = 0, failedPages = 0, fetched = 0, inserted = 0, updated = 0, skipped = 0, total = 0;
        String error = null;
        boolean reachedEnd = false;
        DataSyncLog logRow = null;
        progressPage = 0;
        progressFetched = 0;
        progressTotal = 0;
        progressStartedAt = LocalDateTime.now();
        try {
            logRow = syncLogRepository.save(new DataSyncLog("STANDARD"));
            int rows = Math.max(10, Math.min(1000, props.getPublicData().getRowsPerPage()));
            for (int page = 1; page <= Math.max(1, maxPages); page++) {
                progressPage = page;
                PublicParkingDataClient.PageResult result;
                try {
                    result = fetchWithRetry(page, rows);
                } catch (RuntimeException e) {
                    failedPages++;
                    error = page + "페이지: " + e.getMessage();
                    log.warn("[동기화] 표준데이터 {}페이지를 3번 시도했지만 실패 - 다음 페이지로 넘어갑니다: {}", page, e.getMessage());
                    if (page == 1) break;      // 첫 페이지부터 안 되면 키/네트워크 문제 → 더 시도하지 않음
                    if (total > 0 && (long) page * rows >= total) { reachedEnd = true; break; }
                    continue;
                }
                pages++;
                total = Math.max(total, result.totalCount());
                progressTotal = total;
                if (result.items().isEmpty()) { reachedEnd = true; break; }
                fetched += result.items().size();
                progressFetched = fetched;
                try {
                    int[] counts = tx.execute(status -> upsertPage(result.items()));
                    if (counts != null) {
                        inserted += counts[0];
                        updated += counts[1];
                        skipped += counts[2];
                    }
                } catch (RuntimeException e) {
                    // DB 저장 오류 (컬럼 길이 등) - 이 페이지만 건너뛰고 계속
                    failedPages++;
                    error = page + "페이지 저장 실패: " + e.getMessage();
                    log.warn("[동기화] 표준데이터 {}페이지 저장 실패 - 다음 페이지로 넘어갑니다: {}", page, e.toString());
                }
                log.info("[동기화] 표준데이터 {}페이지 처리 (누적 {}건 / 전체 {}건)", page, fetched, total);
                if (total > 0 && (long) page * rows >= total) { reachedEnd = true; break; }
            }
            if (reachedEnd && fetched == 0 && error == null) {
                error = "API 응답에서 주차장을 0건 읽었습니다 (totalCount=" + total + "). 응답 형식이 바뀌었는지 확인하세요.";
            }
            if (!reachedEnd && error == null) {
                error = "최대 페이지 수(" + maxPages + ")에 도달했습니다. pnc.public-data.sync-max-pages 를 늘리세요.";
            }
            if (inserted + updated > 0) rebuildPlaceLinks();
        } catch (RuntimeException e) {
            error = e.getMessage();
            log.warn("[동기화] 표준데이터 실패: {}", e.toString());
        } finally {
            // 0건을 받고 "끝"으로 판단한 경우는 완료로 치지 않음 (응답 구조를 못 읽은 경우 등 → 다음 시작 때 다시 받음)
            boolean completed = reachedEnd && failedPages == 0 && fetched > 0;
            if (logRow != null) {
                try {
                    logRow.finish(total, pages, failedPages, fetched, inserted, updated, skipped, completed, error);
                    syncLogRepository.save(logRow);
                } catch (RuntimeException e) {
                    log.warn("[동기화] 동기화 기록 저장 실패: {}", e.toString());
                }
            }
            running.set(false);
        }
        return new SyncResult("STANDARD", pages, fetched, inserted, updated, skipped, total, error);
    }

    private PublicParkingDataClient.PageResult fetchWithRetry(int page, int rows) {
        RuntimeException last = null;
        long[] waits = {0, 3000, 8000};
        for (long wait : waits) {
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new BusinessException(ErrorCode.EXTERNAL_API_ERROR, "동기화가 중단되었습니다.");
                }
            }
            try {
                return publicClient.fetchPage(page, rows);
            } catch (RuntimeException e) {
                last = e;
                log.info("[동기화] {}페이지 요청 실패, 다시 시도합니다: {}", page, e.getMessage());
            }
        }
        throw last;
    }

    private int[] upsertPage(List<JsonNode> items) {
        int ins = 0, upd = 0, skip = 0;
        double ratio = props.getReservation().getReservableRatio();
        for (JsonNode n : items) {
            Double lat = JsonUtil.doubleVal(n, "latitude");
            Double lng = JsonUtil.doubleVal(n, "longitude");
            String name = JsonUtil.text(n, "prkplceNm");
            String externalId = JsonUtil.text(n, "prkplceNo");
            if (lat == null || lng == null || name == null || lat < 33 || lat > 39 || lng < 124 || lng > 132) {
                skip++;
                continue;
            }
            String address = JsonUtil.text(n, "rdnmadr", "lnmadr");
            String category = JsonUtil.text(n, "prkplceSe");
            String type = JsonUtil.text(n, "prkplceType");
            int total = JsonUtil.intVal(n, 0, "prkcmprt");
            int reservable = Math.max(1, (int) Math.floor(total * ratio));

            String chargeInfo = JsonUtil.text(n, "parkingchrgeInfo");
            int basicTime = JsonUtil.intVal(n, 0, "basicTime");
            int basicCharge = JsonUtil.intVal(n, 0, "basicCharge");
            int addUnitTime = JsonUtil.intVal(n, 0, "addUnitTime");
            int addUnitCharge = JsonUtil.intVal(n, 0, "addUnitCharge");
            int dayTicket = JsonUtil.intVal(n, 0, "dayCmmtkt");
            boolean free = "무료".equals(chargeInfo) || (basicCharge <= 0 && addUnitCharge <= 0 && dayTicket <= 0);
            int hourly = free ? 0 : hourlyFee(basicTime, basicCharge, addUnitTime, addUnitCharge);
            int daily = free ? 0 : Math.max(0, dayTicket);

            String special = JsonUtil.text(n, "spcmnt");
            String nameAndNote = name + " " + (special == null ? "" : special);
            boolean suvAllowed = !(nameAndNote.contains("기계식") || nameAndNote.contains("타워"));

            String oper = operInfo(n);
            String phone = JsonUtil.text(n, "phoneNumber");

            ParkingLot lot = externalId == null ? null : lotRepository.findFirstByExternalId(externalId).orElse(null);
            boolean isNew = lot == null;
            if (isNew) lot = new ParkingLot(name, address, lat, lng);
            lot.updateInfo(truncate(name, 100), truncate(address, 200), lat, lng, truncate(category, 10), truncate(type, 10),
                    total, reservable, hourly, daily, free, suvAllowed, truncate(oper, 200), truncate(phone, 30),
                    SOURCE_PUBLIC, truncate(externalId, 50));
            lot.updateOvertimeRule(addUnitTime, addUnitCharge);   // 초과 요금 기준 (주차장별)
            lotRepository.save(lot);
            if (isNew) ins++;
            else upd++;
        }
        return new int[]{ins, upd, skip};
    }

    /** 표준데이터 요금 체계(기본시간/기본요금/추가단위) -> 1시간 요금 */
    static int hourlyFee(int basicTime, int basicCharge, int addUnitTime, int addUnitCharge) {
        if (basicTime <= 0) {
            if (addUnitTime > 0 && addUnitCharge > 0) return (int) Math.ceil(60.0 / addUnitTime) * addUnitCharge;
            return Math.max(0, basicCharge);
        }
        if (basicTime >= 60 || addUnitTime <= 0) {
            return Math.max(0, basicCharge);
        }
        int remain = 60 - basicTime;
        int units = (int) Math.ceil((double) remain / addUnitTime);
        return Math.max(0, basicCharge + units * Math.max(0, addUnitCharge));
    }

    private static String operInfo(JsonNode n) {
        StringBuilder sb = new StringBuilder();
        appendTime(sb, "평일", JsonUtil.text(n, "weekdayOperOpenHhmm"), JsonUtil.text(n, "weekdayOperColseHhmm", "weekdayOperCloseHhmm"));
        appendTime(sb, "토", JsonUtil.text(n, "satOperOperOpenHhmm", "satOperOpenHhmm"), JsonUtil.text(n, "satOperCloseHhmm"));
        appendTime(sb, "공휴일", JsonUtil.text(n, "holidayOperOpenHhmm"), JsonUtil.text(n, "holidayCloseOpenHhmm", "holidayOperCloseHhmm"));
        String days = JsonUtil.text(n, "operDay");
        if (days != null) sb.append(sb.isEmpty() ? "" : " / ").append("운영요일: ").append(days);
        return sb.isEmpty() ? null : sb.toString();
    }

    private static void appendTime(StringBuilder sb, String label, String open, String close) {
        if (open == null && close == null) return;
        if (!sb.isEmpty()) sb.append(" / ");
        sb.append(label).append(' ').append(open == null ? "?" : open).append('~').append(close == null ? "?" : close);
    }

    /** 한국교통안전공단 시설정보의 관리ID를 가까운(40m 이내) 주차장에 연결 */
    public SyncResult syncKotsa(String sidoCd, int maxPages) {
        if (!kotsaClient.isConfigured()) {
            return new SyncResult("KOTSA", 0, 0, 0, 0, 0, 0, "공공데이터 serviceKey 가 설정되지 않았습니다.");
        }
        int pages = 0, fetched = 0, linked = 0, skipped = 0, total = 0;
        String error = null;
        try {
            for (int page = 1; page <= Math.max(1, maxPages); page++) {
                KotsaParkingClient.FacilityPage fp = kotsaClient.fetchFacilities(sidoCd, page, 1000);
                pages++;
                total = Math.max(total, fp.totalCount());
                if (fp.items().isEmpty()) break;
                fetched += fp.items().size();
                int[] c = tx.execute(status -> linkKotsa(fp.items()));
                if (c != null) {
                    linked += c[0];
                    skipped += c[1];
                }
                if (total > 0 && page * 1000 >= total) break;
            }
        } catch (RuntimeException e) {
            error = e.getMessage();
            log.warn("[동기화] 한국교통안전공단 실패: {}", error);
        }
        return new SyncResult("KOTSA", pages, fetched, 0, linked, skipped, total, error);
    }

    private int[] linkKotsa(List<KotsaParkingClient.Facility> items) {
        int linked = 0, skipped = 0;
        for (KotsaParkingClient.Facility f : items) {
            double dLat = GeoUtil.latDelta(40);
            double dLng = GeoUtil.lngDelta(f.lat(), 40);
            List<ParkingLot> near = lotRepository.findInBounds(f.lat() - dLat, f.lng() - dLng, f.lat() + dLat, f.lng() + dLng,
                    PageRequest.of(0, 20));
            ParkingLot best = near.stream()
                    .min(Comparator.comparingDouble((ParkingLot l) ->
                            GeoUtil.distanceMeters(f.lat(), f.lng(), l.getLatitude(), l.getLongitude())))
                    .orElse(null);
            if (best == null) {
                skipped++;
                continue;
            }
            best.linkKotsa(f.centerId());
            linked++;
        }
        return new int[]{linked, skipped};
    }

    /**
     * 모든 장소에 대해 반경 1.5km 주차장을 연관주차장으로 다시 계산.
     * synchronized: 시작 시 비동기 동기화와 관리자 API 가 동시에 호출해도 같은 PK 를 중복 삽입하지 않도록 순서대로 실행.
     */
    public synchronized int rebuildPlaceLinks() {
        List<Long> placeIds = placeRepository.findAll().stream().map(Place::getPlaceId).toList();
        int count = 0;
        for (Long placeId : placeIds) {
            Integer c = tx.execute(status -> rebuildPlace(placeId));
            count += c == null ? 0 : c;
        }
        log.info("[동기화] 연관주차장(PLACE_LOT) {}건 생성", count);
        return count;
    }

    private int rebuildPlace(Long placeId) {
        Place place = placeRepository.findById(placeId).orElse(null);
        if (place == null) return 0;
        placeLotRepository.deleteByPlaceId(placeId);
        double lat = place.getLatitude(), lng = place.getLongitude();
        double dLat = GeoUtil.latDelta(PLACE_LINK_RADIUS_M);
        double dLng = GeoUtil.lngDelta(lat, PLACE_LINK_RADIUS_M);
        List<ParkingLot> lots = lotRepository.findInBounds(lat - dLat, lng - dLng, lat + dLat, lng + dLng,
                PageRequest.of(0, 2000));
        List<Object[]> withDist = new ArrayList<>();
        for (ParkingLot l : lots) {
            double d = GeoUtil.distanceMeters(lat, lng, l.getLatitude(), l.getLongitude());
            if (d <= PLACE_LINK_RADIUS_M) withDist.add(new Object[]{l, d});
        }
        withDist.sort(Comparator.comparingDouble((Object[] o) -> (Double) o[1]));
        int n = 0;
        for (Object[] o : withDist) {
            if (n >= PLACE_LINK_MAX) break;
            placeLotRepository.save(new PlaceLot(place, (ParkingLot) o[0], (int) Math.round((Double) o[1])));
            n++;
        }
        return n;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
