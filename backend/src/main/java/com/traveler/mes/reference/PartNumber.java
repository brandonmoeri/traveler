package com.traveler.mes.reference;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "part_numbers")
@Getter @Setter @NoArgsConstructor
public class PartNumber {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String pn;
    private String description;
    @Enumerated(EnumType.STRING)
    private PartTracking tracking;
    private boolean active = true;
}
