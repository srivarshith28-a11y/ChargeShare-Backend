package com.chargeshare.backend;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ChargerPhotoRepository extends JpaRepository<ChargerPhoto, Long> {

    List<ChargerPhoto> findByChargerIdOrderByDisplayOrderAscIdAsc(Long chargerId);

    List<ChargerPhoto> findByChargerIdInOrderByDisplayOrderAscIdAsc(Collection<Long> chargerIds);

    Optional<ChargerPhoto> findByIdAndChargerId(Long id, Long chargerId);

    long countByChargerId(Long chargerId);
}
