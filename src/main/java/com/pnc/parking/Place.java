package com.pnc.parking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 장소 (ERD: PLACE) - 역/건물/랜드마크. 검색어 -> 장소 -> 연관주차장 */
@Entity
@Table(name = "place")
public class Place {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "place_id")
    private Long placeId;

    @Column(name = "name", length = 50, nullable = false)
    private String name;

    /** 지역 / 건물 / 장소 */
    @Column(name = "place_type", length = 10, nullable = false)
    private String placeType;

    @Column(name = "address", length = 200)
    private String address;

    @Column(name = "latitude", nullable = false)
    private Double latitude;

    @Column(name = "longitude", nullable = false)
    private Double longitude;

    protected Place() {
    }

    public Place(String name, String placeType, String address, double latitude, double longitude) {
        this.name = name;
        this.placeType = placeType;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public Long getPlaceId() { return placeId; }
    public String getName() { return name; }
    public String getPlaceType() { return placeType; }
    public String getAddress() { return address; }
    public Double getLatitude() { return latitude; }
    public Double getLongitude() { return longitude; }
}
