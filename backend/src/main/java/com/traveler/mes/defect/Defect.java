package com.traveler.mes.defect;

import com.traveler.mes.auth.User;
import com.traveler.mes.execution.StepExecution;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "defects")
@Getter @Setter @NoArgsConstructor
public class Defect {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String defectNumber;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @Enumerated(EnumType.STRING)
    private DefectSource source;
    private String category;
    private String description;
    /** Where the defect was found (null for a complete unit). */
    @ManyToOne(fetch = FetchType.LAZY)
    private RoutingStep routingStep;
    @ManyToOne(fetch = FetchType.LAZY)
    private StepExecution execution;
    private Long testResultId;
    private Long measurementId;
    @Enumerated(EnumType.STRING)
    private DefectStatus status;
    /** Null when opened by the system (test station). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "opened_by")
    private User openedBy;
    private Instant openedAt;
    private Instant closedAt;
    private String closedNote;
}
