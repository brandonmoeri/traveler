package com.traveler.mes.workorder;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "serial_counters")
@Getter @Setter @NoArgsConstructor
public class SerialCounter {
    @Id
    private String name;
    private long nextValue;
}
