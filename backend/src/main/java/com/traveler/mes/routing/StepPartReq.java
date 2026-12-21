package com.traveler.mes.routing;

import com.traveler.mes.reference.PartNumber;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "step_part_reqs")
@Getter @Setter @NoArgsConstructor
public class StepPartReq {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "routing_step_id")
    private RoutingStep step;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private PartNumber partNumber;
    private int qty;
}
