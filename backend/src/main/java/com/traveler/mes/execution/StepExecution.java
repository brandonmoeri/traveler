package com.traveler.mes.execution;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.Station;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One attempt at one routing step for one unit. */
@Entity
@Table(name = "step_executions")
@Getter @Setter @NoArgsConstructor
public class StepExecution {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private RoutingStep routingStep;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Station station;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operator_id")
    private User operator;
    private int attempt;
    @Enumerated(EnumType.STRING)
    private ExecutionStatus status;
    private Instant startedAt;
    private Instant completedAt;
}
