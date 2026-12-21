package com.traveler.mes.reference;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, Long> {
    boolean existsByPn(String pn);

    boolean existsBySerialPrefix(String serialPrefix);
}
