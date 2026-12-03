package com.pnc.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.pnc.support.TestParkingLots;
import com.pnc.auth.AuthPrincipal;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;

/**
 * DB 락 기반 오버부킹 방지 검증:
 * 예약 가능 1면인 주차장의 같은 시간대에 20명이 동시에 예약하면 정확히 1건만 성공해야 합니다.
 */
@Import(TestParkingLots.class)
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pncconc;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.maximum-pool-size=25",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "pnc.public-data.sync-on-startup=false",
        "pnc.public-data.service-key=",
        "pnc.gemini.api-key=",
        "pnc.naver.client-id=",
        "pnc.naver.client-secret="
})
class ReservationConcurrencyTest {

    @Autowired
    ReservationService reservationService;

    @Autowired
    ParkingLotRepository lotRepository;

    @Test
    void onlyOneOfConcurrentRequestsWinsTheLastSpace() throws Exception {
        // 테스트용 '강남대로 노상 무료주차장' = 예약 가능 1면, 무료 -> 결제 없이 순수 락 동작만 검증
        Long lotId = lotRepository.findAll().stream()
                .filter(l -> l.getName().startsWith("강남대로 노상"))
                .map(ParkingLot::getLotId).findFirst().orElseThrow();
        LocalDate date = LocalDate.now().plusDays(3);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger full = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int n = i;
            futures.add(pool.submit(() -> {
                AuthPrincipal p = new AuthPrincipal("USER", "concurrent" + n, "s" + n);
                ReservationDtos.CreateRequest req = new ReservationDtos.CreateRequest(
                        lotId, date, 10, 2, "11가" + (1000 + n), "GENERAL", "POSTPAY", "ONSITE", null);
                ready.countDown();
                try {
                    start.await();
                    reservationService.create(p, req);
                    success.incrementAndGet();
                } catch (BusinessException e) {
                    if (e.getErrorCode() == ErrorCode.PARKING_FULL) full.incrementAndGet();
                    else other.incrementAndGet();
                } catch (Exception e) {
                    other.incrementAndGet();
                }
                return null;
            }));
        }
        ready.await(10, TimeUnit.SECONDS);
        start.countDown();
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(success.get()).isEqualTo(1);
        assertThat(full.get()).isEqualTo(threads - 1);
        assertThat(other.get()).isZero();
    }
}
