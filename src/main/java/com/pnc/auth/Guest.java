package com.pnc.auth;

import java.time.LocalDateTime;

import com.pnc.common.CarType;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 비회원 (ERD: GUEST) */
@Entity
@Table(name = "guest")
public class Guest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "guest_id")
    private Long guestId;

    @Column(name = "phone", length = 15, nullable = false)
    private String phone;

    @Column(name = "car_number", length = 15)
    private String carNumber;

    @JdbcTypeCode(SqlTypes.VARCHAR)   // DB 의 ENUM 타입 대신 VARCHAR 로 저장 (차종 추가 시 스키마 변경 불필요)
    @Enumerated(EnumType.STRING)
    @Column(name = "car_type", length = 10)
    private CarType carType;

    @Column(name = "is_verified", nullable = false)
    private boolean verified;

    @Column(name = "customer_key", length = 64)
    private String customerKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected Guest() {
    }

    public Guest(String phone, String carNumber, CarType carType, boolean verified) {
        this.phone = phone;
        this.carNumber = carNumber;
        this.carType = carType;
        this.verified = verified;
        this.createdAt = LocalDateTime.now();
    }

    public void updateCar(String carNumber, CarType carType) {
        this.carNumber = carNumber;
        this.carType = carType;
    }

    public void markVerified() {
        this.verified = true;
    }

    public void assignCustomerKey(String customerKey) {
        this.customerKey = customerKey;
    }

    public Long getGuestId() { return guestId; }
    public String getPhone() { return phone; }
    public String getCarNumber() { return carNumber; }
    public CarType getCarType() { return carType; }
    public boolean isVerified() { return verified; }
    public String getCustomerKey() { return customerKey; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
