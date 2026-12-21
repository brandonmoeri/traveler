package com.traveler.mes.testing;

import com.traveler.mes.execution.StepExecution;
import com.traveler.mes.reference.Station;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Every result is stored, including retests and rejects; first-pass yield uses the first per step visit. */
@Entity
@Table(name = "test_results")
@Getter @Setter @NoArgsConstructor
public class TestResult {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String eventId;
    @ManyToOne(fetch = FetchType.LAZY)
    private Unit unit;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Station station;
    @ManyToOne(fetch = FetchType.LAZY)
    private RoutingStep routingStep;
    @ManyToOne(fetch = FetchType.LAZY)
    private StepExecution execution;
    private int schemaVersion;
    private String procedureName;
    private String procedureRevision;
    private int attempt;
    @Enumerated(EnumType.STRING)
    private TestResultEvent.Verdict result;
    @Enumerated(EnumType.STRING)
    private TestResultOutcome outcome;
    private String rejectReason;
    private String equipmentId;
    private String equipmentFirmware;
    private Instant startedAt;
    private Instant completedAt;
    private Instant receivedAt;
    private String payload;
}
