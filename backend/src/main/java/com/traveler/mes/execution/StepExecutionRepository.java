package com.traveler.mes.execution;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface StepExecutionRepository extends JpaRepository<StepExecution, Long> {
    /** SELECT ... FOR UPDATE: concurrent actions on one execution run one after another. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from StepExecution e where e.id = :id")
    Optional<StepExecution> lockById(Long id);

    Optional<StepExecution> findFirstByUnitIdAndRoutingStepIdAndStatus(Long unitId, Long stepId, ExecutionStatus status);

    long countByUnitIdAndRoutingStepId(Long unitId, Long stepId);

    boolean existsByUnitId(Long unitId);

    List<StepExecution> findByUnitIdOrderByIdAsc(Long unitId);
}
