package com.traveler.mes.reference;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PartNumberRepository extends JpaRepository<PartNumber, Long> {
    Optional<PartNumber> findByPn(String pn);
    boolean existsByPn(String pn);
}
