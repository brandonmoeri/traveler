package com.traveler.mes.defect;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReworkReviewRepository extends JpaRepository<ReworkReview, Long> {
    List<ReworkReview> findByUnitIdAndDecisionIsNullOrderByIdAsc(Long unitId);

    List<ReworkReview> findByUnitIdOrderByIdAsc(Long unitId);
}
