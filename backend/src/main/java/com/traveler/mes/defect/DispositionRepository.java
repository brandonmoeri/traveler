package com.traveler.mes.defect;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DispositionRepository extends JpaRepository<Disposition, Long> {
    Optional<Disposition> findByDefectId(Long defectId);

    long countByDefectUnitIdAndDecision(Long unitId, DispositionDecision decision);
}
