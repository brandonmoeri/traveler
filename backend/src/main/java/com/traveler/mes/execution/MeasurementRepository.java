package com.traveler.mes.execution;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeasurementRepository extends JpaRepository<Measurement, Long> {
    List<Measurement> findByExecutionIdOrderByIdAsc(Long executionId);
}
