package com.pnc.parking;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/** 연관주차장 (ERD: PLACE_LOT) - PK(place_id, lot_id), 장소와의 거리(m) */
@Entity
@Table(name = "place_lot")
public class PlaceLot implements Persistable<PlaceLot.PlaceLotId> {

    @EmbeddedId
    private PlaceLotId id;

    @MapsId("placeId")
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "place_id")
    private Place place;

    @MapsId("lotId")
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "lot_id")
    private ParkingLot lot;

    @Column(name = "distance_m", nullable = false)
    private int distanceM;

    /** 복합키 엔티티를 merge 대신 persist 로 저장하기 위한 플래그 */
    @Transient
    private boolean isNew = true;

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    protected PlaceLot() {
    }

    public PlaceLot(Place place, ParkingLot lot, int distanceM) {
        this.id = new PlaceLotId(place.getPlaceId(), lot.getLotId());
        this.place = place;
        this.lot = lot;
        this.distanceM = distanceM;
    }

    public PlaceLotId getId() { return id; }
    public Place getPlace() { return place; }
    public ParkingLot getLot() { return lot; }
    public int getDistanceM() { return distanceM; }

    @Embeddable
    public static class PlaceLotId implements Serializable {

        private static final long serialVersionUID = 1L;

        @Column(name = "place_id")
        private Long placeId;

        @Column(name = "lot_id")
        private Long lotId;

        protected PlaceLotId() {
        }

        public PlaceLotId(Long placeId, Long lotId) {
            this.placeId = placeId;
            this.lotId = lotId;
        }

        public Long getPlaceId() { return placeId; }
        public Long getLotId() { return lotId; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PlaceLotId that)) return false;
            return Objects.equals(placeId, that.placeId) && Objects.equals(lotId, that.lotId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(placeId, lotId);
        }
    }
}
