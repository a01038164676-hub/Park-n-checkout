package com.pnc.parking;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlaceRepository extends JpaRepository<Place, Long> {

    Optional<Place> findFirstByName(String name);

    List<Place> findByNameContainingIgnoreCase(String keyword);
}
