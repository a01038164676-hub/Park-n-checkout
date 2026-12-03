package com.pnc.favorite;

import java.time.LocalDateTime;

import com.pnc.auth.AuthPrincipal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * 즐겨찾기 주차장.
 * owner_key = "U:회원아이디" 또는 "G:비회원번호" (한 사람이 같은 주차장을 두 번 저장하지 않도록 owner_key + lot_id 유일).
 * lot_id 는 외래키를 걸지 않음 - 공공데이터 동기화·정리로 주차장이 지워져도 즐겨찾기 때문에 실패하지 않게 하고,
 * 목록을 볼 때 없어진 주차장은 건너뜀.
 */
@Entity
@Table(name = "favorite",
        uniqueConstraints = @UniqueConstraint(name = "uk_favorite_owner_lot", columnNames = {"owner_key", "lot_id"}),
        indexes = @Index(name = "idx_favorite_owner", columnList = "owner_key, created_at"))
public class Favorite {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "favorite_id")
    private Long favoriteId;

    @Column(name = "owner_key", length = 40, nullable = false)
    private String ownerKey;

    @Column(name = "user_id", length = 20)
    private String userId;

    @Column(name = "guest_id")
    private Long guestId;

    @Column(name = "lot_id", nullable = false)
    private Long lotId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected Favorite() {
    }

    public Favorite(AuthPrincipal owner, Long lotId) {
        this.ownerKey = ownerKey(owner);
        this.userId = owner.userId();
        this.guestId = owner.guestId();
        this.lotId = lotId;
        this.createdAt = LocalDateTime.now();
    }

    public static String ownerKey(AuthPrincipal p) {
        return (p.isUser() ? "U:" : "G:") + p.id();
    }

    public Long getFavoriteId() { return favoriteId; }
    public String getOwnerKey() { return ownerKey; }
    public String getUserId() { return userId; }
    public Long getGuestId() { return guestId; }
    public Long getLotId() { return lotId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
