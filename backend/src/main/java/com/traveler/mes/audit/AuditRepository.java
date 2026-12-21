package com.traveler.mes.audit;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {
    List<AuditEntry> findByEntityTypeAndEntityIdOrderByIdAsc(String entityType, Long entityId);

    @Query("select a from AuditEntry a where a.seq > :after order by a.seq")
    List<AuditEntry> chainAfter(long after, Pageable page);

    long countBySeqIsNull();
}
