package com.traveler.mes.hold;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface HoldRepository extends JpaRepository<Hold, Long> {
    List<Hold> findByUnitIdOrderByIdAsc(Long unitId);

    List<Hold> findByUnitIdAndReleasedAtIsNullOrderByIdAsc(Long unitId);

    long countByUnitIdAndReleasedAtIsNull(Long unitId);

    @Query("select h from Hold h join fetch h.unit where h.releasedAt is null order by h.placedAt")
    List<Hold> findAllActive();
}
