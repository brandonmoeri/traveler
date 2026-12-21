package com.traveler.mes.trace;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TraceActionRepository extends JpaRepository<TraceAction, Long> {
    List<TraceAction> findAllByOrderByIdDesc();
}
