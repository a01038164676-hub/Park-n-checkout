package com.pnc.parking;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** 날짜별 주차요금 (ERD: PARKING_FEE). 해당 날짜 행이 없으면 주차장 기본 요금을 사용합니다. */
@Entity
@Table(name = "parking_fee",
        uniqueConstraints = @UniqueConstraint(name = "uk_fee_lot_date", columnNames = {"lot_id", "apply_date"}))
public class ParkingFee {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fee_id")
    private Long feeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lot_id", nullable = false)
    private ParkingLot lot;

    @Column(name = "apply_date", nullable = false)
    private LocalDate applyDate;

    @Column(name = "hourly_fee", nullable = false)
    private int hourlyFee;

    @Column(name = "daily_fee", nullable = false)
    private int dailyFee;

    protected ParkingFee() {
    }

    public ParkingFee(ParkingLot lot, LocalDate applyDate, int hourlyFee, int dailyFee) {
        this.lot = lot;
        this.applyDate = applyDate;
        this.hourlyFee = hourlyFee;
        this.dailyFee = dailyFee;
    }

    public Long getFeeId() { return feeId; }
    public ParkingLot getLot() { return lot; }
    public LocalDate getApplyDate() { return applyDate; }
    public int getHourlyFee() { return hourlyFee; }
    public int getDailyFee() { return dailyFee; }
}
