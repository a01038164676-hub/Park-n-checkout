-- =====================================================================
--  Park N Checkout (PNC) - MySQL 8.x 스키마 (DBeaver 에서 실행)
--  * 서버를 mysql 프로필로 실행하면 JPA(ddl-auto=update)가 테이블을 자동 생성하므로
--    이 스크립트는 "ERD 와 동일한 FK 까지 만들고 싶을 때" 또는 "DB 를 처음부터 다시 만들 때" 사용합니다.
--  * 실행: DBeaver > MySQL 연결 > SQL 편집기 > 전체 실행(Alt+X)
-- =====================================================================
CREATE DATABASE IF NOT EXISTS pnc DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE pnc;

SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS payment;
DROP TABLE IF EXISTS payment_method;
DROP TABLE IF EXISTS reservation;
DROP TABLE IF EXISTS parking_fee;
DROP TABLE IF EXISTS place_lot;
DROP TABLE IF EXISTS place;
DROP TABLE IF EXISTS parking_lot;
DROP TABLE IF EXISTS login_session;
DROP TABLE IF EXISTS guest;
DROP TABLE IF EXISTS users;
DROP TABLE IF EXISTS common_code;
SET FOREIGN_KEY_CHECKS = 1;

-- ---------------------------------------------------------------- 공통 코드
CREATE TABLE common_code (
    code_id     BIGINT       NOT NULL AUTO_INCREMENT,
    comm_typ_cd VARCHAR(30)  NOT NULL COMMENT '코드 그룹 (CAR_TYPE 등)',
    code        VARCHAR(30)  NOT NULL,
    code_name   VARCHAR(50)  NOT NULL,
    sort_order  INT          NOT NULL,
    use_yn      VARCHAR(1)   NOT NULL DEFAULT 'Y',
    PRIMARY KEY (code_id),
    UNIQUE KEY uk_common_code (comm_typ_cd, code)
) COMMENT '공통 코드';

-- ---------------------------------------------------------------- ① 초기화면 · 로그인
CREATE TABLE users (
    user_id      VARCHAR(20)  NOT NULL COMMENT '아이디',
    password     VARCHAR(255) NOT NULL COMMENT '비밀번호(BCrypt)',
    name         VARCHAR(30)  NOT NULL,
    birth_date   DATE         NULL,
    phone        VARCHAR(15)  NOT NULL,
    email        VARCHAR(100) NOT NULL,
    address      VARCHAR(200) NULL,
    car_type     VARCHAR(10)  NULL COMMENT 'COMPACT(경차)/SMALL(소형)/MIDSIZE(중형)/LARGE(대형)/EV(전기·친환경)/ETC(기타), 예전 값 GENERAL/SUV/VAN',
    car_number   VARCHAR(15)  NULL,
    customer_key VARCHAR(64)  NULL COMMENT '토스 customerKey',
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id),
    UNIQUE KEY uk_users_phone (phone),
    UNIQUE KEY uk_users_email (email)
) COMMENT '회원 (ERD: USER)';

CREATE TABLE guest (
    guest_id     BIGINT       NOT NULL AUTO_INCREMENT,
    phone        VARCHAR(15)  NOT NULL,
    car_number   VARCHAR(15)  NULL,
    car_type     VARCHAR(10)  NULL,
    is_verified  BIT(1)       NOT NULL COMMENT '문자 인증 여부',
    customer_key VARCHAR(64)  NULL,
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (guest_id)
) COMMENT '비회원';

CREATE TABLE login_session (
    session_id VARCHAR(64) NOT NULL,
    user_id    VARCHAR(20) NULL COMMENT '회원 로그인 시',
    guest_id   BIGINT      NULL COMMENT '비회원 인증 시',
    login_type VARCHAR(10) NOT NULL COMMENT 'USER/GUEST',
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    is_active  BIT(1)      NOT NULL COMMENT '로그아웃 시 false',
    PRIMARY KEY (session_id),
    CONSTRAINT fk_session_user  FOREIGN KEY (user_id)  REFERENCES users (user_id),
    CONSTRAINT fk_session_guest FOREIGN KEY (guest_id) REFERENCES guest (guest_id)
) COMMENT '로그인 세션 (user_id, guest_id 중 하나만 값)';

-- ---------------------------------------------------------------- ⑤ 메인화면 · 주차장 검색 · 상세
CREATE TABLE parking_lot (
    lot_id            BIGINT       NOT NULL AUTO_INCREMENT,
    name              VARCHAR(100) NOT NULL,
    address           VARCHAR(200) NULL,
    latitude          DOUBLE       NOT NULL,
    longitude         DOUBLE       NOT NULL,
    lot_category      VARCHAR(10)  NULL COMMENT '공영/민영',
    lot_type          VARCHAR(10)  NULL COMMENT '노외/노상/부설',
    total_spaces      INT          NOT NULL,
    reservable_spaces INT          NOT NULL COMMENT '앱 예약 가능 면수(오버부킹 기준)',
    base_hourly_fee   INT          NOT NULL,
    base_daily_fee    INT          NOT NULL,
    is_free           BIT(1)       NOT NULL,
    suv_allowed       BIT(1)       NOT NULL,
    oper_info         VARCHAR(200) NULL,
    phone             VARCHAR(30)  NULL,
    source            VARCHAR(20)  NOT NULL COMMENT 'SAMPLE/PUBLIC_DATA',
    external_id       VARCHAR(50)  NULL COMMENT '표준데이터 주차장관리번호',
    kotsa_center_id   VARCHAR(40)  NULL COMMENT '한국교통안전공단 주차장 관리ID',
    add_unit_minutes INT          NULL COMMENT '공공데이터 추가단위시간(분) - 초과 요금 기준',
    add_unit_fee     INT          NULL COMMENT '공공데이터 추가단위요금(원)',
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (lot_id),
    KEY idx_lot_lat_lng (latitude, longitude),
    KEY idx_lot_external (external_id),
    KEY idx_lot_kotsa (kotsa_center_id)
) COMMENT '주차장';

CREATE TABLE place (
    place_id   BIGINT       NOT NULL AUTO_INCREMENT,
    name       VARCHAR(50)  NOT NULL,
    place_type VARCHAR(10)  NOT NULL COMMENT '지역/건물/장소',
    address    VARCHAR(200) NULL,
    latitude   DOUBLE       NOT NULL,
    longitude  DOUBLE       NOT NULL,
    PRIMARY KEY (place_id)
) COMMENT '장소';

CREATE TABLE place_lot (
    place_id   BIGINT NOT NULL,
    lot_id     BIGINT NOT NULL,
    distance_m INT    NOT NULL COMMENT '장소와의 거리(m)',
    PRIMARY KEY (place_id, lot_id),
    CONSTRAINT fk_place_lot_place FOREIGN KEY (place_id) REFERENCES place (place_id),
    CONSTRAINT fk_place_lot_lot   FOREIGN KEY (lot_id)   REFERENCES parking_lot (lot_id)
) COMMENT '연관주차장';

CREATE TABLE parking_fee (
    fee_id     BIGINT NOT NULL AUTO_INCREMENT,
    lot_id     BIGINT NOT NULL,
    apply_date DATE   NOT NULL COMMENT '적용 날짜(캘린더)',
    hourly_fee INT    NOT NULL,
    daily_fee  INT    NOT NULL,
    PRIMARY KEY (fee_id),
    UNIQUE KEY uk_fee_lot_date (lot_id, apply_date),
    CONSTRAINT fk_fee_lot FOREIGN KEY (lot_id) REFERENCES parking_lot (lot_id)
) COMMENT '날짜별 주차요금';

-- ---------------------------------------------------------------- ⑥ 예약 · 결제
CREATE TABLE reservation (
    reservation_id   BIGINT       NOT NULL AUTO_INCREMENT,
    lot_id           BIGINT       NOT NULL,
    user_id          VARCHAR(20)  NULL,
    guest_id         BIGINT       NULL,
    visit_date       DATE         NOT NULL,
    start_hour       INT          NOT NULL COMMENT '시작 시각(0~23)',
    usage_hours      INT          NOT NULL COMMENT '이용시간(시간)',
    car_number       VARCHAR(15)  NOT NULL,
    car_type         VARCHAR(10)  NOT NULL,
    pay_timing       VARCHAR(10)  NOT NULL COMMENT 'PREPAY/POSTPAY',
    pay_method       VARCHAR(10)  NOT NULL COMMENT 'CARD/ONSITE',
    method_id        BIGINT       NULL,
    base_fee         INT          NOT NULL,
    discount_amount  INT          NOT NULL,
    discount_rate    DOUBLE       NOT NULL,
    discount_detail  VARCHAR(300) NULL,
    total_fee        INT          NOT NULL COMMENT '예상 요금(할인 후)',
    status           VARCHAR(20)  NOT NULL COMMENT 'PENDING_PAYMENT/CONFIRMED/PAYMENT_FAILED/CHECKED_OUT/CANCELLED',
    overtime_minutes INT          NOT NULL,
    overtime_fee     INT          NOT NULL,
    checkout_at      DATETIME(6)  NULL,
    cancelled_at     DATETIME(6)  NULL,
    created_at       DATETIME(6)  NOT NULL,
    hidden_at        DATETIME(6)  NULL COMMENT '과거예약조회에서 삭제한 시각 (결제 기록 보존용 숨김)',
    PRIMARY KEY (reservation_id),
    KEY idx_resv_lot_date (lot_id, visit_date),
    KEY idx_resv_user (user_id),
    KEY idx_resv_guest (guest_id),
    CONSTRAINT fk_resv_lot   FOREIGN KEY (lot_id)   REFERENCES parking_lot (lot_id),
    CONSTRAINT fk_resv_user  FOREIGN KEY (user_id)  REFERENCES users (user_id),
    CONSTRAINT fk_resv_guest FOREIGN KEY (guest_id) REFERENCES guest (guest_id)
) COMMENT '예약';

CREATE TABLE payment_method (
    method_id    BIGINT       NOT NULL AUTO_INCREMENT,
    user_id      VARCHAR(20)  NULL,
    guest_id     BIGINT       NULL,
    customer_key VARCHAR(64)  NOT NULL,
    billing_key  VARCHAR(200) NOT NULL COMMENT '토스페이먼츠 빌링키',
    card_company VARCHAR(30)  NULL,
    card_number  VARCHAR(30)  NULL COMMENT '마스킹 번호',
    is_active    BIT(1)       NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (method_id),
    CONSTRAINT fk_method_user  FOREIGN KEY (user_id)  REFERENCES users (user_id),
    CONSTRAINT fk_method_guest FOREIGN KEY (guest_id) REFERENCES guest (guest_id)
) COMMENT '결제수단(빌링키)';

CREATE TABLE favorite (
    favorite_id BIGINT      NOT NULL AUTO_INCREMENT,
    owner_key   VARCHAR(40) NOT NULL COMMENT 'U:회원아이디 / G:비회원번호',
    user_id     VARCHAR(20) NULL,
    guest_id    BIGINT      NULL,
    lot_id      BIGINT      NOT NULL COMMENT 'parking_lot.lot_id (주차장이 지워져도 실패하지 않도록 외래키 없음)',
    created_at  DATETIME(6) NOT NULL COMMENT '저장 시각 = 목록 순서',
    PRIMARY KEY (favorite_id),
    CONSTRAINT uk_favorite_owner_lot UNIQUE (owner_key, lot_id),
    INDEX idx_favorite_owner (owner_key, created_at)
) COMMENT '즐겨찾기 주차장';

CREATE TABLE payment (
    pay_id         BIGINT       NOT NULL AUTO_INCREMENT,
    reservation_id BIGINT       NOT NULL,
    method_id      BIGINT       NULL,
    pay_type       VARCHAR(10)  NOT NULL COMMENT 'CARD/ONSITE',
    pay_category   VARCHAR(10)  NOT NULL COMMENT 'PREPAY/POSTPAY/OVERTIME',
    amount         INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL COMMENT 'READY/DONE/FAILED/CANCELED/ONSITE_PENDING',
    error_reason   VARCHAR(200) NULL,
    order_id       VARCHAR(64)  NULL,
    payment_key    VARCHAR(200) NULL,
    paid_at        DATETIME(6)  NULL,
    canceled_at    DATETIME(6)  NULL,
    created_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (pay_id),
    CONSTRAINT fk_pay_resv   FOREIGN KEY (reservation_id) REFERENCES reservation (reservation_id),
    CONSTRAINT fk_pay_method FOREIGN KEY (method_id)      REFERENCES payment_method (method_id)
) COMMENT '결제 (예약 1건당 여러 번 시도 가능)';

-- 공공데이터 동기화 기록 (끝까지 성공했는지 확인해 시작 시 자동 재동기화 여부를 정함)
CREATE TABLE data_sync_log (
    sync_id        BIGINT       NOT NULL AUTO_INCREMENT,
    sync_type      VARCHAR(20)  NOT NULL,
    started_at     DATETIME(6)  NOT NULL,
    finished_at    DATETIME(6)  NULL,
    total_count    INT          NOT NULL DEFAULT 0,
    pages          INT          NOT NULL DEFAULT 0,
    failed_pages   INT          NOT NULL DEFAULT 0,
    fetched        INT          NOT NULL DEFAULT 0,
    inserted       INT          NOT NULL DEFAULT 0,
    updated        INT          NOT NULL DEFAULT 0,
    skipped        INT          NOT NULL DEFAULT 0,
    completed      BIT(1)       NOT NULL DEFAULT 0,
    error_message  VARCHAR(500) NULL,
    PRIMARY KEY (sync_id),
    INDEX idx_sync_type_started (sync_type, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
