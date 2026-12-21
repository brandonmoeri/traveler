package com.traveler.mes.testing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TestResultRepository extends JpaRepository<TestResult, Long> {
    boolean existsByEventId(String eventId);

    long countByExecutionIdAndResult(Long executionId, TestResultEvent.Verdict result);

    List<TestResult> findByUnitIdOrderByIdAsc(Long unitId);
}
