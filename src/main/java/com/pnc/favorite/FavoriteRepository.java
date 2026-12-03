package com.pnc.favorite;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FavoriteRepository extends JpaRepository<Favorite, Long> {

    /** 저장한 순서대로 (먼저 저장한 것이 위) */
    List<Favorite> findByOwnerKeyOrderByCreatedAtAscFavoriteIdAsc(String ownerKey);

    Optional<Favorite> findByOwnerKeyAndLotId(String ownerKey, Long lotId);

    long countByOwnerKey(String ownerKey);
}
