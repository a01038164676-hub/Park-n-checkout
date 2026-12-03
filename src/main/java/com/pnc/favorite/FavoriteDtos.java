package com.pnc.favorite;

import java.time.LocalDateTime;

import com.pnc.parking.ParkingDtos.LotSummary;

import jakarta.validation.constraints.NotNull;

public final class FavoriteDtos {

    private FavoriteDtos() {
    }

    public record FavoriteRequest(@NotNull(message = "주차장 번호(lotId)가 필요합니다") Long lotId) {
    }

    /** 즐겨찾기 한 줄: 저장 순번(1부터) + 저장 시각 + 주차장 요약(오늘 요금) */
    public record FavoriteDto(Long favoriteId, int order, LocalDateTime savedAt, LotSummary lot) {
    }
}
