package com.traveler.mes.lot;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LotRepository extends JpaRepository<Lot, Long> {
    Optional<Lot> findByPartNumberIdAndLotNumber(Long partNumberId, String lotNumber);

    List<Lot> findAllByOrderByIdDesc();

    List<Lot> findByPartNumberIdOrderByIdDesc(Long partNumberId);
}
