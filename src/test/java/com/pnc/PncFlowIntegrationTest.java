package com.pnc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pnc.support.TestParkingLots;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.payment.PaymentMethodRepository;
import com.pnc.payment.TossPaymentsClient;

/**
 * 회원가입 -> 지도/검색 -> 카드 등록 -> 선불/후불 예약 -> Express Pay 출차 정산 -> 취소/환불 전체 흐름.
 * 외부 결제(토스)는 Mock, 공공데이터/네이버/Gemini 는 키를 비워 호출하지 않습니다.
 */
@Import(TestParkingLots.class)
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pncflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "pnc.public-data.sync-on-startup=false",
        "pnc.public-data.service-key=",
        "pnc.gemini.api-key=",
        "pnc.naver.client-id=",
        "pnc.naver.client-secret="
})
@AutoConfigureMockMvc
class PncFlowIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper om;

    @Autowired
    ParkingLotRepository lotRepository;

    @MockitoBean
    TossPaymentsClient tossClient;

    private JsonNode call(MvcResult r) throws Exception {
        return om.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String signup() throws Exception {
        String id = "u" + UUID.randomUUID().toString().substring(0, 8);
        String phone = "010" + String.format("%08d", Math.abs(id.hashCode()) % 100_000_000);
        Map<String, Object> body = Map.of(
                "memberType", "USER", "userId", id, "password", "password123", "name", "테스터",
                "phone", phone, "email", id + "@pnc.test", "carNumber", "12가3456", "carType", "COMPACT");
        MvcResult r = mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn();
        return call(r).path("data").path("accessToken").asText();
    }

    private Long testLotId(String namePrefix) {
        return lotRepository.findAll().stream()
                .filter(l -> l.getName().startsWith(namePrefix))
                .map(ParkingLot::getLotId)
                .findFirst().orElseThrow();
    }

    @Test
    void publicApisWork() throws Exception {
        MvcResult map = mvc.perform(get("/parking/map")
                        .param("swLat", "37.49").param("swLng", "127.02").param("neLat", "37.51").param("neLng", "127.04"))
                .andExpect(status().isOk()).andReturn();
        assertThat(call(map).path("data").size()).isGreaterThan(0);

        MvcResult search = mvc.perform(get("/parking/search").param("keyword", "강남역"))
                .andExpect(status().isOk()).andReturn();
        assertThat(call(search).path("data").path("matchedBy").asText()).isEqualTo("PLACE");
        assertThat(call(search).path("data").path("lots").size()).isGreaterThan(0);

        MvcResult ai = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"강남역 근처 SUV 주차 가능한 저렴한 곳\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode aiData = call(ai).path("data");
        assertThat(aiData.path("engine").asText()).isEqualTo("RULE");
        assertThat(aiData.path("criteria").path("carType").asText()).isEqualTo("SUV");
        assertThat(aiData.path("criteria").path("sortBy").asText()).isEqualTo("PRICE");
        for (JsonNode lot : aiData.path("lots")) {
            assertThat(lot.path("suvAllowed").asBoolean()).isTrue();
        }

        // AI 검색 3단계: 1단계 키워드 조건(민영) -> 2단계 반경 1km -> 3단계 저렴한 순
        MvcResult ai3 = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"강남역 주변에 저렴한 민영 주차장\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode d3 = call(ai3).path("data");
        assertThat(d3.path("criteria").path("category").asText()).isEqualTo("PRIVATE");
        assertThat(d3.path("criteria").path("radiusMeters").asInt()).isEqualTo(1000);
        assertThat(d3.path("stages").path("keywordMatched").asInt())
                .isGreaterThanOrEqualTo(d3.path("stages").path("withinRadius").asInt());
        assertThat(d3.path("lots").size()).isGreaterThan(0);
        int prev = -1;
        for (JsonNode lot : d3.path("lots")) {
            assertThat(lot.path("lotCategory").asText()).contains("민영");
            assertThat(lot.path("distanceM").asInt()).isLessThanOrEqualTo(1000);
            int fee = lot.path("free").asBoolean() ? 0 : lot.path("hourlyFee").asInt();
            if (fee > 0) {
                assertThat(fee).isGreaterThanOrEqualTo(prev);
                prev = fee;
            }
        }

        assertThat(d3.path("sort").asText()).isEqualTo("AI");
        assertThat(d3.path("aiOrder").size()).isEqualTo(d3.path("lots").size());

        // 사용자가 고른 정렬: 거리순 / 높은가격순 (1·2단계 결과는 같고 순서만 다름)
        MvcResult near = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"강남역 주변에 저렴한 민영 주차장\",\"sort\":\"DISTANCE\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode dn = call(near).path("data");
        assertThat(dn.path("sort").asText()).isEqualTo("DISTANCE");
        assertThat(dn.path("lots").size()).isEqualTo(d3.path("lots").size());
        int prevD = -1;
        for (JsonNode lot : dn.path("lots")) {
            assertThat(lot.path("distanceM").asInt()).isGreaterThanOrEqualTo(prevD);
            prevD = lot.path("distanceM").asInt();
        }
        MvcResult high = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"강남역 주변에 저렴한 민영 주차장\",\"sort\":\"PRICE_DESC\"}"))
                .andExpect(status().isOk()).andReturn();
        int prevH = Integer.MAX_VALUE;
        for (JsonNode lot : call(high).path("data").path("lots")) {
            int fee = lot.path("hourlyFee").asInt();
            if (!lot.path("free").asBoolean() && fee > 0) {
                assertThat(fee).isLessThanOrEqualTo(prevH);
                prevH = fee;
            }
        }

        // 장소 목록에 없는 이름 -> 공공데이터 주차장의 위도·경도로 위치를 찾음 (이름에 '걷고싶은거리' 가 들어간 주차장)
        MvcResult byLot = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"걷고싶은거리 근처 저렴한 주차장\",\"lat\":35.87,\"lng\":128.6}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode dl = call(byLot).path("data");
        assertThat(dl.path("center").path("lat").asDouble()).isBetween(37.54, 37.57);
        assertThat(dl.path("lots").size()).isGreaterThan(0);

        // 어디서도 못 찾는 장소 -> 지금 지도 위치(대구)로 몰래 검색하지 않고 멈춤
        MvcResult unknown = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"쿠쿠루삥뽕 근처 저렴한 주차장\",\"lat\":35.87,\"lng\":128.6}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode du = call(unknown).path("data");
        assertThat(du.path("lots").size()).isZero();
        assertThat(du.path("message").asText()).contains("위치를 찾지 못했습니다");
        MvcResult unknownKw = mvc.perform(get("/parking/search").param("keyword", "쿠쿠루삥뽕")
                        .param("lat", "35.87").param("lng", "128.6"))
                .andExpect(status().isOk()).andReturn();
        assertThat(call(unknownKw).path("data").path("lots").size()).isZero();

        // '무료 제외' -> 무료 주차장이 결과에 없어야 함
        MvcResult aiPaid = mvc.perform(post("/parking/search/ai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"강남역 무료 제외 주차장\"}"))
                .andExpect(status().isOk()).andReturn();
        for (JsonNode lot : call(aiPaid).path("data").path("lots")) {
            assertThat(lot.path("free").asBoolean()).isFalse();
        }

        Long lotId = testLotId("강남역 공영");
        mvc.perform(get("/parking/" + lotId)).andExpect(status().isOk());
        mvc.perform(get("/parking/" + lotId + "/status")).andExpect(status().isOk());
        mvc.perform(get("/parking/999999")).andExpect(status().isNotFound());
        mvc.perform(get("/common/code/CAR_TYPE")).andExpect(status().isOk());
        mvc.perform(get("/common/config")).andExpect(status().isOk());
    }

    @Test
    void protectedApisRequireLogin() throws Exception {
        mvc.perform(get("/reservation/my")).andExpect(status().isUnauthorized());
        mvc.perform(post("/payment/checkout").contentType(MediaType.APPLICATION_JSON).content("{\"reservationId\":1}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void postpayOnsiteReservationAndExpressPayCheckout() throws Exception {
        String token = signup();
        Long lotId = testLotId("여의도 공영");
        LocalDate date = LocalDate.now().plusDays(1);

        MvcResult created = mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lotId, "visitDate", date.toString(),
                                "startHour", 9, "usageHours", 2, "payTiming", "POSTPAY", "payMethod", "ONSITE"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode resv = call(created).path("data");
        assertThat(resv.path("status").asText()).isEqualTo("CONFIRMED");
        // 경차 + 공영 -> 50% 할인 자동 적용
        assertThat(resv.path("discountAmount").asInt()).isGreaterThan(0);
        long id = resv.path("reservationId").asLong();

        // 예약 종료(11:00) 1시간 30분 뒤 출차 -> 초과 90분
        // 여의도 공영(테스트) 초과 요금 기준: 5분마다 200원 (공영 = 1시간 2,400원 / 12) -> 18단위 x 200원 = 3,600원
        MvcResult co = mvc.perform(post("/payment/checkout").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("reservationId", id, "exitTime", date + "T12:30:00"))))
                .andExpect(status().isOk()).andReturn();
        JsonNode coData = call(co).path("data");
        assertThat(coData.path("overtimeMinutes").asInt()).isEqualTo(90);
        assertThat(coData.path("overtimeFee").asInt()).isEqualTo(3600);
        assertThat(coData.path("onsiteAmount").asInt()).isGreaterThan(3600);
        assertThat(coData.path("reservationStatus").asText()).isEqualTo("CHECKED_OUT");

        // 출차 완료 -> 나의 예약(current)에서 빠지고 과거예약조회(past)에 나타남 -> 선택 삭제하면 숨김
        JsonNode current = call(mvc.perform(get("/reservation/my").param("scope", "current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(current.findValuesAsText("reservationId")).doesNotContain(String.valueOf(id));
        JsonNode past = call(mvc.perform(get("/reservation/my").param("scope", "past").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(past.findValuesAsText("reservationId")).contains(String.valueOf(id));
        mvc.perform(post("/reservation/history/delete").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("reservationIds", java.util.List.of(id)))))
                .andExpect(status().isOk());
        JsonNode pastAfter = call(mvc.perform(get("/reservation/my").param("scope", "past").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(pastAfter.findValuesAsText("reservationId")).doesNotContain(String.valueOf(id));

        // 같은 예약을 다시 정산하면 409
        mvc.perform(post("/payment/checkout").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("reservationId", id))))
                .andExpect(status().isConflict());
    }

    @Test
    void prepayWithBillingKeyThenOvertimeAutoChargeAndCancel() throws Exception {
        String token = signup();

        // 1) 카드 등록 (토스 Mock)
        MvcResult prep = mvc.perform(get("/payment/card/prepare").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        String customerKey = call(prep).path("data").path("customerKey").asText();
        when(tossClient.issueBillingKey(eq("auth-test"), eq(customerKey)))
                .thenReturn(new TossPaymentsClient.BillingKeyResult("billing-test", customerKey, "신한", "4330****1234"));
        when(tossClient.charge(eq("billing-test"), eq(customerKey), anyInt(), anyString(), anyString()))
                .thenReturn(new TossPaymentsClient.ChargeResult(true, "pay-" + UUID.randomUUID(), null, null));
        when(tossClient.cancel(anyString(), anyString())).thenReturn(new TossPaymentsClient.CancelResult(true, null, null));

        mvc.perform(post("/payment/card").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("authKey", "auth-test", "customerKey", customerKey))))
                .andExpect(status().isOk());

        // 2) 선불 예약 -> 즉시 결제
        Long lotId = testLotId("서울역 공영");
        LocalDate date = LocalDate.now().plusDays(2);
        MvcResult created = mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lotId, "visitDate", date.toString(),
                                "startHour", 10, "usageHours", 3, "payTiming", "PREPAY"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode resv = call(created).path("data");
        assertThat(resv.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(resv.path("payments").get(0).path("status").asText()).isEqualTo("DONE");
        long id = resv.path("reservationId").asLong();

        // 3) 취소 -> 환불
        MvcResult cancel = mvc.perform(put("/reservation/" + id + "/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        assertThat(call(cancel).path("data").path("refundedAmount").asInt()).isGreaterThan(0);

        // 취소한 예약은 이용 날짜가 남아 있어도 바로 과거예약조회로 이동
        JsonNode cur = call(mvc.perform(get("/reservation/my").param("scope", "current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(cur.findValuesAsText("reservationId")).doesNotContain(String.valueOf(id));
        JsonNode hist = call(mvc.perform(get("/reservation/my").param("scope", "past").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(hist.findValuesAsText("reservationId")).contains(String.valueOf(id));

        // 4) 다시 선불 예약 후 초과 출차 -> 초과요금 자동 결제
        MvcResult created2 = mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lotId, "visitDate", date.toString(),
                                "startHour", 14, "usageHours", 1, "payTiming", "PREPAY"))))
                .andExpect(status().isCreated()).andReturn();
        long id2 = call(created2).path("data").path("reservationId").asLong();
        MvcResult co = mvc.perform(post("/payment/checkout").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("reservationId", id2, "exitTime", date + "T15:40:00"))))
                .andExpect(status().isOk()).andReturn();
        JsonNode coData = call(co).path("data");
        // 40분 초과, 서울역 공영(테스트) 기준 5분마다 170원 (1시간 2,000원 / 12, 10원 반올림) -> 8단위 x 170원 = 1,360원
        assertThat(coData.path("overtimeMinutes").asInt()).isEqualTo(40);
        assertThat(coData.path("overtimeFee").asInt()).isEqualTo(1360);
        assertThat(coData.path("chargedAmount").asInt()).isEqualTo(1360);
        assertThat(coData.path("payment").path("payCategory").asText()).isEqualTo("OVERTIME");
    }

    @Test
    void prepayWithoutCardIsRejected() throws Exception {
        String token = signup();
        Long lotId = testLotId("잠실역 공영");
        mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lotId, "visitDate", LocalDate.now().plusDays(1).toString(),
                                "startHour", 10, "usageHours", 1, "payTiming", "PREPAY"))))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------ 같은 차량 같은 시간 중복예약

    private MvcResult reserve(String token, Long lotId, LocalDate date, int start, int hours, String car) throws Exception {
        return mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lotId, "visitDate", date.toString(),
                                "startHour", start, "usageHours", hours, "carNumber", car,
                                "payTiming", "POSTPAY", "payMethod", "ONSITE"))))
                .andReturn();
    }

    private static String randomCar() {
        return (10 + ThreadLocalRandom.current().nextInt(89)) + "하" + (1000 + ThreadLocalRandom.current().nextInt(9000));
    }

    @Test
    void sameCarOverlappingReservationIsRejected() throws Exception {
        String token = signup();
        LocalDate date = LocalDate.now().plusDays(5);
        String car = randomCar();
        Long lotA = testLotId("여의도 공영");
        Long lotB = testLotId("서울역 공영");

        assertThat(reserve(token, lotA, date, 10, 2, car).getResponse().getStatus()).isEqualTo(201);

        // 같은 차량 + 같은 주차장 + 겹치는 시간 -> 409 DUPLICATE_RESERVATION
        MvcResult dup = reserve(token, lotA, date, 11, 1, car);
        assertThat(dup.getResponse().getStatus()).isEqualTo(409);
        assertThat(call(dup).path("code").asText()).isEqualTo("DUPLICATE_RESERVATION");

        // 다른 주차장이어도 같은 차량이 겹치면 409 (차량 번호 공백은 무시)
        String spaced = car.substring(0, car.indexOf('하') + 1) + " " + car.substring(car.indexOf('하') + 1);
        assertThat(reserve(token, lotB, date, 9, 2, spaced).getResponse().getStatus()).isEqualTo(409);

        // 바로 이어지는 시간(12시 시작)은 겹치지 않으므로 가능
        assertThat(reserve(token, lotA, date, 12, 1, car).getResponse().getStatus()).isEqualTo(201);

        // 다른 차량은 같은 시간도 가능 (자리가 남아 있으면)
        assertThat(reserve(token, lotA, date, 10, 2, randomCar()).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void simultaneousDuplicateRequestsCreateOnlyOne() throws Exception {
        String token = signup();
        LocalDate date = LocalDate.now().plusDays(6);
        String car = randomCar();
        Long lot = testLotId("서울역 공영");

        // 더블클릭/여러 탭처럼 같은 요청 5개를 동시에 보냄 -> 1개만 성공, 나머지는 409
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<Integer>> jobs = new ArrayList<>();
            for (int i = 0; i < 5; i++) jobs.add(() -> reserve(token, lot, date, 15, 2, car).getResponse().getStatus());
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(jobs)) codes.add(f.get());
            assertThat(codes).filteredOn(c -> c == 201).hasSize(1);
            assertThat(codes).filteredOn(c -> c == 409).hasSize(4);
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------ 비회원 결제수단: 로그아웃하면 삭제

    @Autowired
    PaymentMethodRepository methodRepository;

    /** 비회원 인증(개발 모드 인증번호) -> access token */
    private String guestLogin(String phone, String car) throws Exception {
        MvcResult sms = mvc.perform(post("/auth/guest/sms/send").contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("phone", phone))))
                .andExpect(status().isOk()).andReturn();
        String code = call(sms).path("data").path("devCode").asText();
        MvcResult r = mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("memberType", "GUEST", "phone", phone,
                                "verificationCode", code, "carNumber", car, "carType", "GENERAL"))))
                .andExpect(status().isOk()).andReturn();
        return call(r).path("data").path("accessToken").asText();
    }

    private Long registerGuestCard(String token, String authKey) throws Exception {
        MvcResult prep = mvc.perform(get("/payment/card/prepare").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        String customerKey = call(prep).path("data").path("customerKey").asText();
        when(tossClient.issueBillingKey(eq(authKey), eq(customerKey)))
                .thenReturn(new TossPaymentsClient.BillingKeyResult("billing-" + authKey, customerKey, "신한", "4330****9999"));
        MvcResult reg = mvc.perform(post("/payment/card").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("authKey", authKey, "customerKey", customerKey))))
                .andExpect(status().isOk()).andReturn();
        return call(reg).path("data").path("methodId").asLong();
    }

    private int cardCount(String token) throws Exception {
        MvcResult r = mvc.perform(get("/payment/card").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        return call(r).path("data").size();
    }

    private static String randomPhone() {
        return "010" + (10000000 + ThreadLocalRandom.current().nextInt(89999999));
    }

    @Test
    void guestCardIsDeletedOnLogout() throws Exception {
        String phone = randomPhone();
        String car = randomCar();
        String token = guestLogin(phone, car);
        Long methodId = registerGuestCard(token, "auth-guest-" + UUID.randomUUID());
        assertThat(cardCount(token)).isEqualTo(1);

        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        // 예약에 쓰이지 않은 카드는 행까지 삭제
        assertThat(methodRepository.findById(methodId)).isEmpty();

        // 같은 번호로 다시 비회원 인증해도 카드가 없음
        String again = guestLogin(phone, car);
        assertThat(cardCount(again)).isZero();
    }

    @Test
    void guestCardUsedByReservationIsHiddenButKeptForAutoPay() throws Exception {
        String phone = randomPhone();
        String car = randomCar();
        String token = guestLogin(phone, car);
        Long methodId = registerGuestCard(token, "auth-guest-" + UUID.randomUUID());

        // 카드 후불 예약 -> 예약에 결제수단 번호가 저장됨 (출차 자동결제에 사용)
        Long lot = testLotId("서울역 공영");
        MvcResult res = mvc.perform(post("/reservation").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("lotId", lot, "visitDate", LocalDate.now().plusDays(7).toString(),
                                "startHour", 9, "usageHours", 1, "carNumber", car,
                                "payTiming", "POSTPAY", "payMethod", "CARD", "methodId", methodId))))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(201);

        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        // 목록에서는 사라지지만(비활성) 출차 자동결제를 위해 행은 남음
        assertThat(methodRepository.findById(methodId)).hasValueSatisfying(m -> assertThat(m.isActive()).isFalse());
        String again = guestLogin(phone, car);
        assertThat(cardCount(again)).isZero();
    }

    @Test
    void guestCardLeftWithoutLogoutIsRemovedOnNextGuestLogin() throws Exception {
        String phone = randomPhone();
        String car = randomCar();
        String token = guestLogin(phone, car);
        registerGuestCard(token, "auth-guest-" + UUID.randomUUID());
        // 로그아웃 없이 창을 닫은 경우 -> 다음 비회원 인증 때 정리
        String again = guestLogin(phone, car);
        assertThat(cardCount(again)).isZero();
    }

    // ------------------------------------------------------------ 즐겨찾기

    private List<Long> favoriteLotIds(String token) throws Exception {
        MvcResult r = mvc.perform(get("/favorite").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        List<Long> ids = new ArrayList<>();
        for (JsonNode f : call(r).path("data")) ids.add(f.path("lot").path("lotId").asLong());
        return ids;
    }

    private void addFavorite(String token, Long lotId) throws Exception {
        mvc.perform(post("/favorite").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lotId\":" + lotId + "}"))
                .andExpect(status().isOk());
    }

    @Test
    void favoritesKeepSavedOrderAndAreSeparatedPerUser() throws Exception {
        mvc.perform(get("/favorite")).andExpect(status().isUnauthorized());

        String token = signup();
        Long a = testLotId("코엑스몰");
        Long b = testLotId("강남역 공영");
        Long c = testLotId("서울역 공영");
        addFavorite(token, a);
        addFavorite(token, b);
        addFavorite(token, c);
        addFavorite(token, a);   // 다시 눌러도 중복 저장 안 되고 순서도 그대로
        assertThat(favoriteLotIds(token)).containsExactly(a, b, c);

        MvcResult list = mvc.perform(get("/favorite").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        JsonNode first = call(list).path("data").get(0);
        assertThat(first.path("order").asInt()).isEqualTo(1);
        assertThat(first.path("lot").path("name").asText()).startsWith("코엑스몰");

        mvc.perform(delete("/favorite/" + b).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(delete("/favorite/" + b).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        assertThat(favoriteLotIds(token)).containsExactly(a, c);

        // 다른 사람의 즐겨찾기는 보이지 않음
        assertThat(favoriteLotIds(signup())).isEmpty();

        mvc.perform(post("/favorite").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lotId\":999999}"))
                .andExpect(status().isNotFound());
    }
}
