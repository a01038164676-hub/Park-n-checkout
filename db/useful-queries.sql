-- =====================================================================
--  PNC - DBeaver 에서 자주 쓰는 확인용 쿼리 (MySQL / H2 공통)
-- =====================================================================

-- 1) 주차장 데이터 현황 (PUBLIC_DATA = 공공데이터, MANUAL = 직접 등록, SAMPLE = 예전 버전의 더미 → db/remove-sample-data.sql 로 삭제)
SELECT source, COUNT(*) AS cnt FROM parking_lot GROUP BY source;

-- 2) 강남역 주변 주차장 (요금 낮은 순)
SELECT lot_id, name, lot_category, base_hourly_fee, base_daily_fee, reservable_spaces, suv_allowed
FROM parking_lot
WHERE latitude BETWEEN 37.490 AND 37.506 AND longitude BETWEEN 127.018 AND 127.038
ORDER BY base_hourly_fee;

-- 3) 장소 -> 연관주차장 (거리순)
SELECT p.name AS place, l.name AS lot, pl.distance_m
FROM place p
JOIN place_lot pl ON pl.place_id = p.place_id
JOIN parking_lot l ON l.lot_id = pl.lot_id
WHERE p.name = '강남역'
ORDER BY pl.distance_m;

-- 4) 최근 예약 + 결제 기록
SELECT r.reservation_id, r.visit_date, r.start_hour, r.usage_hours, r.status, r.pay_timing, r.pay_method,
       r.total_fee, r.overtime_fee, p.pay_category, p.amount, p.status AS pay_status, p.error_reason
FROM reservation r
LEFT JOIN payment p ON p.reservation_id = r.reservation_id
ORDER BY r.reservation_id DESC, p.pay_id;

-- 5) 시간대별 점유 현황 (오버부킹 확인용) - lot_id, 날짜를 바꿔서 사용
SELECT lot_id, visit_date, start_hour, usage_hours, status, car_number
FROM reservation
WHERE lot_id = 1 AND visit_date = CURRENT_DATE AND status IN ('CONFIRMED', 'PENDING_PAYMENT')
ORDER BY start_hour;

-- 6) 활성 로그인 세션
SELECT session_id, login_type, user_id, guest_id, created_at, expires_at, is_active
FROM login_session ORDER BY created_at DESC;

-- 7) 공통 코드
SELECT * FROM common_code ORDER BY comm_typ_cd, sort_order;

-- 공공데이터 동기화 기록 (completed = 끝까지 받았는지)
SELECT sync_id, started_at, finished_at, completed, total_count, fetched, inserted, updated, skipped, failed_pages, error_message
FROM data_sync_log ORDER BY started_at DESC;

-- [중복예약 찾기] 같은 차량(공백 무시)이 같은 날 시간이 겹치게 잡은 유효 예약 쌍
-- (2026-11 수정 전에 생긴 중복을 DBeaver 에서 찾아 한쪽을 취소/정리할 때 사용)
SELECT a.reservation_id AS 예약A, b.reservation_id AS 예약B,
       a.car_number, a.visit_date,
       CONCAT(a.start_hour, '~', a.start_hour + a.usage_hours, '시') AS 시간A, la.name AS 주차장A,
       CONCAT(b.start_hour, '~', b.start_hour + b.usage_hours, '시') AS 시간B, lb.name AS 주차장B,
       a.status AS 상태A, b.status AS 상태B, a.user_id, a.guest_id
FROM reservation a
JOIN reservation b
  ON a.reservation_id < b.reservation_id
 AND REPLACE(a.car_number, ' ', '') = REPLACE(b.car_number, ' ', '')
 AND a.visit_date = b.visit_date
 AND a.start_hour < b.start_hour + b.usage_hours
 AND b.start_hour < a.start_hour + a.usage_hours
JOIN parking_lot la ON la.lot_id = a.lot_id
JOIN parking_lot lb ON lb.lot_id = b.lot_id
WHERE a.status IN ('CONFIRMED', 'PENDING_PAYMENT')
  AND b.status IN ('CONFIRMED', 'PENDING_PAYMENT')
ORDER BY a.visit_date DESC, a.car_number;

-- 정리 예: 나중에 만든 쪽(예약B)을 취소 상태로 (결제가 있었다면 앱에서 취소해야 환불됨)
-- UPDATE reservation SET status = 'CANCELLED', cancelled_at = NOW() WHERE reservation_id = ?;

-- [비회원 결제수단 정리] 수정 전에 남아 있던 비회원 카드 한 번에 정리 (DBeaver 에서 1회 실행)
-- 1) 예약·결제에 쓰이지 않은 비회원 카드는 삭제
DELETE FROM payment_method
WHERE guest_id IS NOT NULL
  AND method_id NOT IN (SELECT method_id FROM reservation WHERE method_id IS NOT NULL)
  AND method_id NOT IN (SELECT method_id FROM payment WHERE method_id IS NOT NULL);
-- 2) 예약에 쓰인 카드는 목록에서만 숨김 (출차 자동결제에는 계속 사용됨)
UPDATE payment_method SET is_active = FALSE WHERE guest_id IS NOT NULL AND is_active = TRUE;

-- ------------------------------------------------------------------
-- [즐겨찾기] 사람별 저장 목록 (저장한 순서)
-- ------------------------------------------------------------------
SELECT f.owner_key, f.created_at, f.lot_id, l.name, l.lot_category, l.address
FROM favorite f
LEFT JOIN parking_lot l ON l.lot_id = f.lot_id
ORDER BY f.owner_key, f.created_at, f.favorite_id;

-- 지워진 주차장을 가리키는 즐겨찾기 (화면에서는 자동으로 건너뜀, 정리하려면 DELETE)
SELECT f.* FROM favorite f LEFT JOIN parking_lot l ON l.lot_id = f.lot_id WHERE l.lot_id IS NULL;
-- DELETE f FROM favorite f LEFT JOIN parking_lot l ON l.lot_id = f.lot_id WHERE l.lot_id IS NULL;
