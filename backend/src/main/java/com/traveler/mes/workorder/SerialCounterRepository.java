package com.traveler.mes.workorder;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SerialCounterRepository extends JpaRepository<SerialCounter, String> {
    /** SELECT ... FOR UPDATE: concurrent releases queue up instead of reusing numbers. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SerialCounter c where c.name = :name")
    Optional<SerialCounter> lockByName(String name);
}
