package com.pnc.admin;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.pnc.common.CommonCode;
import com.pnc.common.CommonCodeRepository;
import com.pnc.config.PncProperties;
import com.pnc.parking.ParkingFeeRepository;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.parking.Place;
import com.pnc.parking.PlaceLotRepository;
import com.pnc.parking.PlaceRepository;
import com.pnc.reservation.ReservationRepository;

/**
 * 서버 시작 시 기초 데이터 적재 (이미 있으면 건너뜀 - 여러 번 실행해도 안전)
 * 1) 공통 코드  2) 장소(역/랜드마크 좌표 - 장소 이름 검색의 기준점, 실제 주소·좌표)
 * 3) 예전 버전이 만든 샘플(더미) 주차장 정리  4) 연관주차장 계산  5) 공공데이터 백그라운드 동기화
 *
 * 샘플(더미) 주차장은 더 이상 만들지 않습니다. 주차장은 공공데이터 또는 DBeaver 로 직접 넣은 데이터만 씁니다.
 * (테스트용 주차장은 src/test 의 TestParkingLots 가 테스트 DB 에만 만듭니다)
 */
@Component
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final CommonCodeRepository codeRepository;
    private final PlaceRepository placeRepository;
    private final PlaceLotRepository placeLotRepository;
    private final ParkingLotRepository lotRepository;
    private final ParkingFeeRepository feeRepository;
    private final ParkingDataSyncService syncService;
    private final ReservationRepository reservationRepository;
    private final PncProperties props;
    private final TransactionTemplate tx;

    public DataSeeder(CommonCodeRepository codeRepository, PlaceRepository placeRepository,
                      PlaceLotRepository placeLotRepository, ParkingLotRepository lotRepository,
                      ParkingFeeRepository feeRepository, ParkingDataSyncService syncService,
                      ReservationRepository reservationRepository,
                      PncProperties props, PlatformTransactionManager transactionManager) {
        this.reservationRepository = reservationRepository;
        this.codeRepository = codeRepository;
        this.placeRepository = placeRepository;
        this.placeLotRepository = placeLotRepository;
        this.lotRepository = lotRepository;
        this.feeRepository = feeRepository;
        this.syncService = syncService;
        this.props = props;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        tx.executeWithoutResult(s -> seedCodes());
        tx.executeWithoutResult(s -> seedPlaces());
        Integer removed = tx.execute(s -> removeLegacySampleLots());
        if ((removed != null && removed > 0) || placeLotRepository.count() == 0) {
            syncService.rebuildPlaceLinks();
        }
        log.info("[초기화] 주차장 {}건, 장소 {}건 준비 완료", lotRepository.count(), placeRepository.count());

        if (props.getPublicData().isSyncOnStartup()) {
            syncService.syncOnStartupAsync();
        }
    }

    private void seedCodes() {
        code("CAR_TYPE", "COMPACT", "경차", 1);
        code("CAR_TYPE", "SMALL", "소형", 2);
        code("CAR_TYPE", "MIDSIZE", "중형", 3);
        code("CAR_TYPE", "LARGE", "대형", 4);
        code("CAR_TYPE", "EV", "전기·친환경차", 5);
        code("CAR_TYPE", "ETC", "기타", 6);
        // 이전 버전 데이터 호환 (화면에서는 선택 불가)
        code("CAR_TYPE", "GENERAL", "일반", 90);
        code("CAR_TYPE", "SUV", "SUV", 91);
        code("CAR_TYPE", "VAN", "승합", 92);
        code("PAY_TIMING", "PREPAY", "선불", 1);
        code("PAY_TIMING", "POSTPAY", "후불", 2);
        code("PAY_METHOD", "CARD", "등록 카드", 1);
        code("PAY_METHOD", "ONSITE", "현장 결제", 2);
        code("RESERVATION_STATUS", "PENDING_PAYMENT", "결제 대기", 1);
        code("RESERVATION_STATUS", "CONFIRMED", "예약 확정", 2);
        code("RESERVATION_STATUS", "PAYMENT_FAILED", "결제 실패", 3);
        code("RESERVATION_STATUS", "CHECKED_OUT", "출차 완료", 4);
        code("RESERVATION_STATUS", "CANCELLED", "예약 취소", 5);
        code("PAYMENT_STATUS", "READY", "결제 요청", 1);
        code("PAYMENT_STATUS", "DONE", "결제 완료", 2);
        code("PAYMENT_STATUS", "FAILED", "결제 실패", 3);
        code("PAYMENT_STATUS", "CANCELED", "결제 취소", 4);
        code("PAYMENT_STATUS", "ONSITE_PENDING", "현장 결제 대기", 5);
        code("PAY_CATEGORY", "PREPAY", "선결제", 1);
        code("PAY_CATEGORY", "POSTPAY", "후불 정산", 2);
        code("PAY_CATEGORY", "OVERTIME", "초과 요금", 3);
        code("PLACE_TYPE", "AREA", "지역", 1);
        code("PLACE_TYPE", "BUILDING", "건물", 2);
        code("PLACE_TYPE", "SPOT", "장소", 3);
    }

    private void code(String type, String code, String name, int order) {
        if (!codeRepository.existsByCommTypCdAndCode(type, code)) {
            codeRepository.save(new CommonCode(type, code, name, order));
        }
    }

    private void seedPlaces() {
        if (placeRepository.count() > 0) return;
        List<Place> places = List.of(
                new Place("강남역", "장소", "서울 강남구 강남대로 396", 37.4979, 127.0276),
                new Place("신논현역", "장소", "서울 강남구 봉은사로 102", 37.5045, 127.0250),
                new Place("역삼역", "장소", "서울 강남구 테헤란로 156", 37.5007, 127.0363),
                new Place("삼성역", "장소", "서울 강남구 테헤란로 538", 37.5089, 127.0631),
                new Place("코엑스", "건물", "서울 강남구 영동대로 513", 37.5115, 127.0595),
                new Place("고속터미널", "장소", "서울 서초구 신반포로 194", 37.5049, 127.0049),
                new Place("잠실역", "장소", "서울 송파구 올림픽로 265", 37.5133, 127.1001),
                new Place("롯데월드", "건물", "서울 송파구 올림픽로 240", 37.5111, 127.0982),
                new Place("홍대입구역", "장소", "서울 마포구 양화로 160", 37.5572, 126.9245),
                new Place("합정역", "장소", "서울 마포구 양화로 55", 37.5495, 126.9139),
                new Place("신촌역", "장소", "서울 서대문구 신촌로 90", 37.5552, 126.9369),
                new Place("서울역", "장소", "서울 용산구 한강대로 405", 37.5547, 126.9707),
                new Place("시청역", "장소", "서울 중구 세종대로 101", 37.5657, 126.9769),
                new Place("광화문", "장소", "서울 종로구 세종대로 172", 37.5710, 126.9768),
                new Place("명동역", "장소", "서울 중구 퇴계로 126", 37.5609, 126.9863),
                new Place("종로3가역", "장소", "서울 종로구 돈화문로 30", 37.5704, 126.9921),
                new Place("동대문역사문화공원역", "장소", "서울 중구 을지로 279", 37.5651, 127.0079),
                new Place("이태원역", "장소", "서울 용산구 이태원로 177", 37.5345, 126.9946),
                new Place("용산역", "장소", "서울 용산구 한강대로23길 55", 37.5299, 126.9648),
                new Place("여의도역", "장소", "서울 영등포구 여의나루로 40", 37.5216, 126.9243),
                new Place("영등포역", "장소", "서울 영등포구 경인로 846", 37.5157, 126.9076),
                new Place("건대입구역", "장소", "서울 광진구 아차산로 243", 37.5404, 127.0692),
                new Place("성수역", "장소", "서울 성동구 아차산로 100", 37.5446, 127.0559),
                new Place("왕십리역", "장소", "서울 성동구 왕십리광장로 17", 37.5612, 127.0371),
                new Place("서울대병원", "건물", "서울 종로구 대학로 101", 37.5796, 126.9990),
                new Place("세브란스병원", "건물", "서울 서대문구 연세로 50-1", 37.5622, 126.9408),
                new Place("삼성서울병원", "건물", "서울 강남구 일원로 81", 37.4881, 127.0855),
                new Place("서울아산병원", "건물", "서울 송파구 올림픽로43길 88", 37.5268, 127.1082),
                new Place("판교역", "장소", "경기 성남시 분당구 판교역로 160", 37.3948, 127.1112),
                new Place("수원역", "장소", "경기 수원시 팔달구 덕영대로 924", 37.2659, 127.0000),
                new Place("인천공항", "건물", "인천 중구 공항로 272", 37.4602, 126.4407),
                new Place("부산역", "장소", "부산 동구 중앙대로 206", 35.1151, 129.0414),
                new Place("해운대", "지역", "부산 해운대구 해운대해변로 264", 35.1587, 129.1604),
                new Place("대전역", "장소", "대전 동구 중앙로 215", 36.3324, 127.4342),
                new Place("동대구역", "장소", "대구 동구 동대구로 550", 35.8793, 128.6286)
        );
        placeRepository.saveAll(places);
        log.info("[초기화] 장소 {}건 등록", places.size());
    }

    /**
     * 예전 버전이 만든 샘플(더미) 주차장(source = 'SAMPLE') 정리.
     * 예약이 한 건도 없는 샘플 주차장은 날짜별 요금·연관주차장과 함께 삭제합니다.
     * 예약이 걸린 샘플 주차장은 예약 기록을 지키기 위해 자동으로 지우지 않습니다
     * → DBeaver 에서 db/remove-sample-data.sql 을 실행하면 예약까지 모두 지웁니다.
     * @return 삭제한 주차장 수
     */
    private int removeLegacySampleLots() {
        List<Long> ids = new ArrayList<>(lotRepository.findAllBySource("SAMPLE").stream()
                .map(ParkingLot::getLotId).toList());
        if (ids.isEmpty()) return 0;
        List<Long> withReservations = reservationRepository.findLotIdsWithReservations(ids);
        ids.removeAll(withReservations);
        if (!ids.isEmpty()) {
            feeRepository.deleteByLotIds(ids);
            placeLotRepository.deleteByLotIds(ids);
            lotRepository.deleteAllByIdInBatch(ids);
            log.info("[초기화] 예전 버전의 샘플(더미) 주차장 {}건을 삭제했습니다.", ids.size());
        }
        if (!withReservations.isEmpty()) {
            log.warn("[초기화] 예약이 걸린 샘플 주차장 {}건은 남겨 두었습니다 (번호 {}). "
                    + "모두 지우려면 DBeaver 에서 db/remove-sample-data.sql 을 실행하세요.", withReservations.size(), withReservations);
        }
        return ids.size();
    }
}
