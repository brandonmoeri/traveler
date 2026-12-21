package com.traveler.mes.reference;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "products")
@Getter @Setter @NoArgsConstructor
public class Product {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String pn;
    private String name;
    private String serialPrefix;
    /** Printed on the unit label next to the serial. */
    private String revision = "A";
}
