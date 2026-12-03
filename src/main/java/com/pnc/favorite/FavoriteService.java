package com.pnc.favorite;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.pnc.auth.AuthPrincipal;
import com.pnc.common.BusinessException;
import com.pnc.common.ErrorCode;
import com.pnc.favorite.FavoriteDtos.FavoriteDto;
import com.pnc.parking.ParkingLot;
import com.pnc.parking.ParkingLotRepository;
import com.pnc.parking.ParkingService;

@Service
public class FavoriteService {

    /** 한 사람당 최대 개수 (드롭다운이 너무 길어지지 않게) */
    static final int MAX_FAVORITES = 100;

    private final FavoriteRepository favoriteRepository;
    private final ParkingLotRepository lotRepository;
    private final ParkingService parkingService;

    public FavoriteService(FavoriteRepository favoriteRepository, ParkingLotRepository lotRepository,
                           ParkingService parkingService) {
        this.favoriteRepository = favoriteRepository;
        this.lotRepository = lotRepository;
        this.parkingService = parkingService;
    }

    /** 저장한 순서대로. 그 사이 지워진 주차장은 건너뜀 */
    @Transactional(readOnly = true)
    public List<FavoriteDto> list(AuthPrincipal p) {
        requireLogin(p);
        List<Favorite> favs = favoriteRepository.findByOwnerKeyOrderByCreatedAtAscFavoriteIdAsc(Favorite.ownerKey(p));
        if (favs.isEmpty()) return List.of();
        Map<Long, ParkingLot> lots = lotRepository.findAllById(favs.stream().map(Favorite::getLotId).toList())
                .stream().collect(Collectors.toMap(ParkingLot::getLotId, Function.identity()));
        List<ParkingLot> present = new ArrayList<>();
        for (Favorite f : favs) {
            ParkingLot lot = lots.get(f.getLotId());
            if (lot != null) present.add(lot);
        }
        Map<Long, com.pnc.parking.ParkingDtos.LotSummary> summaries = parkingService.summaries(present, LocalDate.now());
        List<FavoriteDto> result = new ArrayList<>();
        int order = 1;
        for (Favorite f : favs) {
            var s = summaries.get(f.getLotId());
            if (s == null) continue;
            result.add(new FavoriteDto(f.getFavoriteId(), order++, f.getCreatedAt(), s));
        }
        return result;
    }

    /** 즐겨찾기에 추가 (이미 있으면 그대로 - 저장 순서도 바뀌지 않음) */
    @Transactional
    public FavoriteDto add(AuthPrincipal p, Long lotId) {
        requireLogin(p);
        ParkingLot lot = lotRepository.findById(lotId).orElseThrow(() -> new BusinessException(ErrorCode.LOT_NOT_FOUND));
        String key = Favorite.ownerKey(p);
        Favorite fav = favoriteRepository.findByOwnerKeyAndLotId(key, lotId).orElse(null);
        if (fav == null) {
            if (favoriteRepository.countByOwnerKey(key) >= MAX_FAVORITES) {
                throw new BusinessException(ErrorCode.INVALID_INPUT,
                        "즐겨찾기는 " + MAX_FAVORITES + "곳까지 저장할 수 있습니다. 쓰지 않는 즐겨찾기를 지워 주세요.");
            }
            try {
                fav = favoriteRepository.saveAndFlush(new Favorite(p, lotId));
            } catch (DataIntegrityViolationException e) {
                // 두 번 빠르게 눌러 동시에 저장된 경우 - 먼저 저장된 것을 그대로 사용
                fav = favoriteRepository.findByOwnerKeyAndLotId(key, lotId).orElseThrow(() -> e);
            }
        }
        var summary = parkingService.summaries(List.of(lot), LocalDate.now()).get(lotId);
        return new FavoriteDto(fav.getFavoriteId(), 0, fav.getCreatedAt(), summary);
    }

    /** 즐겨찾기에서 빼기 (없어도 오류 아님) */
    @Transactional
    public boolean remove(AuthPrincipal p, Long lotId) {
        requireLogin(p);
        return favoriteRepository.findByOwnerKeyAndLotId(Favorite.ownerKey(p), lotId)
                .map(f -> { favoriteRepository.delete(f); return true; })
                .orElse(false);
    }

    private static void requireLogin(AuthPrincipal p) {
        if (p == null) throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
}
