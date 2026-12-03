package com.pnc.support;

import java.time.DayOfWeek;
import java.time.LocalDate;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.pnc.admin.ParkingDataSyncService;
import com.pnc.parking.ParkingFee;
import com.pnc.parking.ParkingFeeRepository;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;

/**
 * 테스트 전용 주차장 (앱에는 더미 데이터가 없으므로 테스트 DB 에만 만듦).
 * 사용: 테스트 클래스에 @Import(TestParkingLots.class)
 * 이름·요금·예약 가능 면수는 테스트의 기대값(초과요금 3,600원 / 1,360원, 동시예약 1면 등)과 맞춰져 있습니다.
 */
@TestComponent
@Order(Ordered.LOWEST_PRECEDENCE)
public class TestParkingLots implements ApplicationRunner {

    public static final String SOURCE = "TEST";

    private final ParkingLotRepository lotRepository;
    private final ParkingFeeRepository feeRepository;
    private final ParkingDataSyncService syncService;
    private final TransactionTemplate tx;

    public TestParkingLots(ParkingLotRepository lotRepository, ParkingFeeRepository feeRepository,
                           ParkingDataSyncService syncService, PlatformTransactionManager transactionManager) {
        this.lotRepository = lotRepository;
        this.feeRepository = feeRepository;
        this.syncService = syncService;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (lotRepository.countBySource(SOURCE) > 0) return;
        tx.executeWithoutResult(s -> create());
        syncService.rebuildPlaceLinks();   // 장소(강남역 등) -> 주변 주차장 연결
    }

    private void create() {
        lot("강남역 공영주차장(테스트)", "서울 강남구 강남대로 지하 396", 37.4985, 127.0290, "공영", "노외", 120, 3, 3000, 30000, false, true);
        lot("테헤란로 기계식 주차타워(테스트)", "서울 강남구 테헤란로 129", 37.5003, 127.0335, "민영", "부설", 60, 2, 4000, 0, false, false);
        lot("강남대로 노상 무료주차장(테스트)", "서울 강남구 강남대로 382", 37.4960, 127.0255, "공영", "노상", 20, 1, 0, 0, true, true);
        lot("홍대입구 공영주차장(테스트)", "서울 마포구 양화로 156", 37.5565, 126.9230, "공영", "노외", 80, 3, 3000, 24000, false, true);
        lot("홍대 걷고싶은거리 민영주차장(테스트)", "서울 마포구 어울마당로 100", 37.5550, 126.9215, "민영", "노외", 40, 2, 2400, 0, false, true);
        lot("서울역 공영주차장(테스트)", "서울 용산구 한강대로 405", 37.5540, 126.9700, "공영", "노외", 150, 4, 2000, 20000, false, true);
        lot("여의도 공영주차장(테스트)", "서울 영등포구 여의나루로 50", 37.5220, 126.9250, "공영", "노외", 100, 3, 2400, 25000, false, true);
        lot("잠실역 공영주차장(테스트)", "서울 송파구 올림픽로 269", 37.5128, 127.1010, "공영", "노외", 200, 5, 1800, 18000, false, true);
        lot("코엑스몰 주차장(테스트)", "서울 강남구 영동대로 513", 37.5118, 127.0600, "민영", "부설", 300, 5, 4800, 45000, false, true);
        lot("판교역 환승주차장(테스트)", "경기 성남시 분당구 판교역로 166", 37.3945, 127.1105, "민영", "노외", 120, 3, 2000, 15000, false, true);
        lot("시청 앞 공영주차장(테스트)", "서울 중구 세종대로 110", 37.5655, 126.9775, "공영", "노외", 90, 2, 3000, 0, false, true);
        lot("성수동 민영주차장(테스트)", "서울 성동구 아차산로 104", 37.5442, 127.0565, "민영", "노외", 50, 2, 2400, 20000, false, true);

        // 날짜별 요금(PARKING_FEE): 코엑스 주말 할증, 강남역 공영 주말 인하
        LocalDate today = LocalDate.now();
        for (ParkingLot lot : lotRepository.findAllBySource(SOURCE)) {
            for (int i = 0; i < 14; i++) {
                LocalDate d = today.plusDays(i);
                boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
                if (!weekend) continue;
                if (lot.getName().startsWith("코엑스")) feeRepository.save(new ParkingFee(lot, d, 6000, 50000));
                else if (lot.getName().startsWith("강남역 공영")) feeRepository.save(new ParkingFee(lot, d, 2400, 24000));
            }
        }
    }

    private void lot(String name, String address, double lat, double lng, String category, String type,
                     int total, int reservable, int hourly, int daily, boolean free, boolean suvAllowed) {
        ParkingLot lot = new ParkingLot(name, address, lat, lng);
        lot.updateInfo(name, address, lat, lng, category, type, total, reservable, hourly, daily, free, suvAllowed,
                "평일 00:00~24:00 / 토 00:00~24:00 / 공휴일 00:00~24:00", null, SOURCE, null);
        int[] rule = overtimeRule(category, type, hourly);
        lot.updateOvertimeRule(rule[0], rule[1]);
        lotRepository.save(lot);
    }

    /** 공영 5분 단위(1시간 요금/12), 민영 부설 10분 단위(1시간 요금 x1.2/6), 그 밖 10분 단위(1시간 요금/6), 10원 반올림 */
    static int[] overtimeRule(String category, String type, int hourly) {
        if (hourly <= 0) return new int[]{0, 0};
        if (category != null && category.contains("공영")) return new int[]{5, round10(hourly / 12.0)};
        if (type != null && type.contains("부설")) return new int[]{10, round10(hourly * 1.2 / 6.0)};
        return new int[]{10, round10(hourly / 6.0)};
    }

    private static int round10(double v) {
        return (int) (Math.round(v / 10.0) * 10);
    }
}
