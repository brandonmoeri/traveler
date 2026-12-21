package com.traveler.mes.execution;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PartInstallRepository extends JpaRepository<PartInstall, Long> {
    List<PartInstall> findByUnitIdOrderByIdAsc(Long unitId);

    /** Active installs on a unit made at a routing step, across all attempts of that step. */
    @Query("""
            select p from PartInstall p
            where p.unit.id = :unitId and p.execution.routingStep.id = :stepId and p.removedAt is null
            order by p.id
            """)
    List<PartInstall> activeAtStep(Long unitId, Long stepId);

    /** Every install (active or removed) of one part lot, for lot trace. */
    @Query("""
            select p from PartInstall p join fetch p.unit
            where p.partNumber.id = :partNumberId and p.lotNumber = :lot
            order by p.id
            """)
    List<PartInstall> findByLot(Long partNumberId, String lot);

    /** Who currently holds this serialized part, if anyone. */
    @Query("""
            select p from PartInstall p join fetch p.unit
            where p.partNumber.id = :partNumberId and p.partSerial = :partSerial and p.removedAt is null
            """)
    List<PartInstall> activeBySerial(Long partNumberId, String partSerial);
}
