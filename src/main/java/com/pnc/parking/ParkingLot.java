package com.pnc.parking;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * 주차장 (ERD: PARKING_LOT)
 * ERD 기본 컬럼(lot_id, name, address, latitude, longitude) + 요금/면수/외부연동 컬럼
 */
@Entity
@Table(name = "parking_lot", indexes = {
        @Index(name = "idx_lot_lat_lng", columnList = "latitude, longitude"),
        @Index(name = "idx_lot_external", columnList = "external_id"),
        @Index(name = "idx_lot_kotsa", columnList = "kotsa_center_id")
})
public class ParkingLot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "lot_id")
    private Long lotId;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "address", length = 200)
    private String address;

    @Column(name = "latitude", nullable = false)
    private Double latitude;

    @Column(name = "longitude", nullable = false)
    private Double longitude;

    /** 공영 / 민영 */
    @Column(name = "lot_category", length = 10)
    private String lotCategory;

    /** 노외 / 노상 / 부설 */
    @Column(name = "lot_type", length = 10)
    private String lotType;

    @Column(name = "total_spaces", nullable = false)
    private int totalSpaces;

    /** 앱으로 예약 가능한 논리적 주차면 수 (오버부킹 판단 기준) */
    @Column(name = "reservable_spaces", nullable = false)
    private int reservableSpaces;

    /** 1시간 기준 요금(원) */
    @Column(name = "base_hourly_fee", nullable = false)
    private int baseHourlyFee;

    /** 종일 요금(원), 0 이면 종일권 없음 */
    @Column(name = "base_daily_fee", nullable = false)
    private int baseDailyFee;

    @Column(name = "is_free", nullable = false)
    private boolean free;

    @Column(name = "suv_allowed", nullable = false)
    private boolean suvAllowed = true;

    @Column(name = "oper_info", length = 200)
    private String operInfo;

    @Column(name = "phone", length = 30)
    private String phone;

    /** PUBLIC_DATA (공공데이터) / MANUAL (직접 등록) */
    @Column(name = "source", length = 20, nullable = false)
    private String source;

    /** 전국주차장정보표준데이터 주차장관리번호 */
    @Column(name = "external_id", length = 50)
    private String externalId;

    /** 한국교통안전공단 주차장 관리 ID (실시간 잔여면 조회용) */
    @Column(name = "kotsa_center_id", length = 40)
    private String kotsaCenterId;

    /** 공공데이터 추가단위시간(분) - 초과 요금 계산 기준 (정보 없으면 null) */
    @Column(name = "add_unit_minutes")
    private Integer addUnitMinutes;

    /** 공공데이터 추가단위요금(원) */
    @Column(name = "add_unit_fee")
    private Integer addUnitFee;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected ParkingLot() {
    }

    public ParkingLot(String name, String address, double latitude, double longitude) {
        this.name = name;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
        this.source = "MANUAL";
        this.reservableSpaces = 1;
        this.updatedAt = LocalDateTime.now();
    }

    public void updateInfo(String name, String address, double latitude, double longitude,
                           String lotCategory, String lotType, int totalSpaces, int reservableSpaces,
                           int baseHourlyFee, int baseDailyFee, boolean free, boolean suvAllowed,
                           String operInfo, String phone, String source, String externalId) {
        this.name = name;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
        this.lotCategory = lotCategory;
        this.lotType = lotType;
        this.totalSpaces = Math.max(0, totalSpaces);
        this.reservableSpaces = Math.max(1, reservableSpaces);
        this.baseHourlyFee = Math.max(0, baseHourlyFee);
        this.baseDailyFee = Math.max(0, baseDailyFee);
        this.free = free;
        this.suvAllowed = suvAllowed;
        this.operInfo = operInfo;
        this.phone = phone;
        this.source = source;
        this.externalId = externalId;
        this.updatedAt = LocalDateTime.now();
    }

    /** 초과 요금 기준 저장 (0 이하 값은 "정보 없음"으로 저장) */
    public void updateOvertimeRule(int unitMinutes, int unitFee) {
        boolean valid = !free && unitMinutes > 0 && unitFee > 0;
        this.addUnitMinutes = valid ? unitMinutes : null;
        this.addUnitFee = valid ? unitFee : null;
    }

    public Integer getAddUnitMinutes() { return addUnitMinutes; }

    public Integer getAddUnitFee() { return addUnitFee; }

    public boolean hasOvertimeRule() { return addUnitMinutes != null && addUnitFee != null; }

    public void linkKotsa(String kotsaCenterId) {
        this.kotsaCenterId = kotsaCenterId;
        this.updatedAt = LocalDateTime.now();
    }

    public boolean isPublicLot() {
        return lotCategory != null && lotCategory.contains("공영");
    }

    public Long getLotId() { return lotId; }
    public String getName() { return name; }
    public String getAddress() { return address; }
    public Double getLatitude() { return latitude; }
    public Double getLongitude() { return longitude; }
    public String getLotCategory() { return lotCategory; }
    public String getLotType() { return lotType; }
    public int getTotalSpaces() { return totalSpaces; }
    public int getReservableSpaces() { return reservableSpaces; }
    public int getBaseHourlyFee() { return baseHourlyFee; }
    public int getBaseDailyFee() { return baseDailyFee; }
    public boolean isFree() { return free; }
    public boolean isSuvAllowed() { return suvAllowed; }
    public String getOperInfo() { return operInfo; }
    public String getPhone() { return phone; }
    public String getSource() { return source; }
    public String getExternalId() { return externalId; }
    public String getKotsaCenterId() { return kotsaCenterId; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
