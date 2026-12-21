package com.traveler.mes.reference;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "stations")
@Getter @Setter @NoArgsConstructor
public class Station {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String code;
    private String name;
    @Enumerated(EnumType.STRING)
    private StationKind kind;
    private boolean active = true;
    /** Automatic retests allowed after a FAIL at this test station; null = configured default. */
    private Integer autoRetests;
    /** One line in v1; the column exists so a second line or site is a data change. */
    private Long lineId = 1L;

    /** "STN-06 Harness Install", as shown to technicians. */
    public String label() {
        return code + " " + name;
    }
}
