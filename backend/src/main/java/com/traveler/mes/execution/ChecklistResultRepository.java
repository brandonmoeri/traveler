package com.traveler.mes.execution;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChecklistResultRepository extends JpaRepository<ChecklistResult, Long> {
    List<ChecklistResult> findByExecutionId(Long executionId);

    Optional<ChecklistResult> findByExecutionIdAndItemId(Long executionId, Long itemId);
}
