package com.traveler.mes.unit;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface UnitRepository extends JpaRepository<Unit, Long>, JpaSpecificationExecutor<Unit> {
    Optional<Unit> findBySerial(String serial);

    List<Unit> findByWorkOrderIdOrderBySerial(Long workOrderId);

    List<Unit> findByWorkOrderIdAndStatusOrderBySerialDesc(Long workOrderId, UnitStatus status);

    @Query("select count(e) > 0 from StepExecution e where e.unit.workOrder.id = :workOrderId")
    boolean anyStarted(Long workOrderId);

    @Query("select u.status, count(u) from Unit u where u.workOrder.id = :workOrderId group by u.status")
    List<Object[]> countByStatus(Long workOrderId);

    @Query("select count(u) from Unit u where u.workOrder.id = :workOrderId and u.status not in :done")
    long countOpenInWorkOrder(Long workOrderId, Collection<UnitStatus> done);

    /** Units at a station that a technician can work now, oldest arrival first. */
    @Query("""
            select u from Unit u
            where u.currentStep.station.id = :stationId
              and u.status in (com.traveler.mes.unit.UnitStatus.QUEUED, com.traveler.mes.unit.UnitStatus.IN_PROCESS)
            order by u.stepEnteredAt, u.serial
            """)
    List<Unit> queueAtStation(Long stationId);
}
