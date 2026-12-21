package com.traveler.mes.testing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StationApiKeyRepository extends JpaRepository<StationApiKey, Long> {
    @Query("select k from StationApiKey k join fetch k.station where k.keyHash = :hash and k.revokedAt is null")
    Optional<StationApiKey> findActiveByHash(String hash);

    List<StationApiKey> findByStationIdOrderByIdDesc(Long stationId);

    List<StationApiKey> findByStationIdAndRevokedAtIsNull(Long stationId);
}
