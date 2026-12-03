package com.pnc.auth;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.pnc.common.CarType;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 회원 (ERD: USER). 예약어 충돌을 피하기 위해 테이블명은 users */
@Entity
@Table(name = "users")
public class User {

    @Id
    @Column(name = "user_id", length = 20)
    private String userId;

    @Column(name = "password", length = 255, nullable = false)
    private String password;

    @Column(name = "name", length = 30, nullable = false)
    private String name;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Column(name = "phone", length = 15, nullable = false, unique = true)
    private String phone;

    @Column(name = "email", length = 100, nullable = false, unique = true)
    private String email;

    @Column(name = "address", length = 200)
    private String address;

    @JdbcTypeCode(SqlTypes.VARCHAR)   // DB 의 ENUM 타입 대신 VARCHAR 로 저장 (차종 추가 시 스키마 변경 불필요)
    @Enumerated(EnumType.STRING)
    @Column(name = "car_type", length = 10)
    private CarType carType;

    @Column(name = "car_number", length = 15)
    private String carNumber;

    /** 토스페이먼츠 customerKey (빌링키 발급 시 사용, 최초 결제수단 등록 때 생성) */
    @Column(name = "customer_key", length = 64)
    private String customerKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected User() {
    }

    public User(String userId, String password, String name, LocalDate birthDate, String phone,
                String email, String address, CarType carType, String carNumber) {
        this.userId = userId;
        this.password = password;
        this.name = name;
        this.birthDate = birthDate;
        this.phone = phone;
        this.email = email;
        this.address = address;
        this.carType = carType;
        this.carNumber = carNumber;
        this.createdAt = LocalDateTime.now();
    }

    public void updateCar(String carNumber, CarType carType) {
        this.carNumber = carNumber;
        this.carType = carType;
    }

    public void updateContact(String phone, String email) {
        this.phone = phone;
        this.email = email;
    }

    public void updateBirthDate(java.time.LocalDate birthDate) {
        this.birthDate = birthDate;
    }

    public void changePassword(String encodedPassword) {
        this.password = encodedPassword;
    }

    public void assignCustomerKey(String customerKey) {
        this.customerKey = customerKey;
    }

    public String getUserId() { return userId; }
    public String getPassword() { return password; }
    public String getName() { return name; }
    public LocalDate getBirthDate() { return birthDate; }
    public String getPhone() { return phone; }
    public String getEmail() { return email; }
    public String getAddress() { return address; }
    public CarType getCarType() { return carType; }
    public String getCarNumber() { return carNumber; }
    public String getCustomerKey() { return customerKey; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
