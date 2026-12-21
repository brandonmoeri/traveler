package com.traveler.mes.defect;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DefectRepository extends JpaRepository<Defect, Long> {
    List<Defect> findByStatusOrderByOpenedAtAscIdAsc(DefectStatus status);

    List<Defect> findAllByOrderByIdDesc();

    List<Defect> findByUnitIdOrderByIdAsc(Long unitId);

    List<Defect> findByUnitIdAndStatus(Long unitId, DefectStatus status);
}
