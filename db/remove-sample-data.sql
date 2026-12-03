-- =====================================================================
--  예전 버전이 만든 샘플(더미) 주차장 완전 삭제 (MySQL / H2 공통, DBeaver 에서 실행)
--
--  서버는 시작할 때 "예약이 없는" 샘플 주차장을 자동으로 지웁니다.
--  이 스크립트는 샘플 주차장에 걸린 예약·결제 기록까지 모두 지웁니다 (되돌릴 수 없음).
--  실행 전에 0) 확인 쿼리로 지워질 건수를 먼저 보세요.
--  DBeaver 가 수동 커밋 모드면 마지막에 Commit 을 누르세요.
-- =====================================================================

-- 0) 확인: 지워질 건수
SELECT
  (SELECT COUNT(*) FROM parking_lot WHERE source = 'SAMPLE') AS 샘플_주차장,
  (SELECT COUNT(*) FROM reservation WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE')) AS 샘플_예약,
  (SELECT COUNT(*) FROM payment WHERE reservation_id IN (
      SELECT reservation_id FROM reservation WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE'))) AS 샘플_결제기록;

-- 1) 샘플 주차장 예약의 결제 기록
DELETE FROM payment
WHERE reservation_id IN (
  SELECT reservation_id FROM reservation
  WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE'));

-- 2) 샘플 주차장 예약
DELETE FROM reservation
WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE');

-- 3) 샘플 주차장의 날짜별 요금, 장소 연결
DELETE FROM parking_fee WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE');
DELETE FROM place_lot   WHERE lot_id IN (SELECT lot_id FROM parking_lot WHERE source = 'SAMPLE');

-- 4) 샘플 주차장
DELETE FROM parking_lot WHERE source = 'SAMPLE';

-- 5) 확인: SAMPLE 이 없어야 함
SELECT source, COUNT(*) AS cnt FROM parking_lot GROUP BY source;
