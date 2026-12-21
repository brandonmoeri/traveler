package com.traveler.mes.routing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RoutingRepository extends JpaRepository<Routing, Long> {
    List<Routing> findByProductIdOrderByVersionDesc(Long productId);

    List<Routing> findAllByOrderByProductIdAscVersionDesc();

    Optional<Routing> findByProductIdAndStatus(Long productId, RoutingStatus status);

    boolean existsByProductIdAndStatus(Long productId, RoutingStatus status);

    @Query("select coalesce(max(r.version), 0) from Routing r where r.product.id = :productId")
    int maxVersion(Long productId);
}
