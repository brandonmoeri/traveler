package com.traveler.mes.trace;

import com.traveler.mes.auth.User;
import com.traveler.mes.defect.Defect;
import com.traveler.mes.hold.Hold;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "trace_action_units")
@Getter @Setter @NoArgsConstructor
public class TraceActionUnit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private TraceAction traceAction;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @ManyToOne(fetch = FetchType.LAZY)
    private Hold hold;
    @Enumerated(EnumType.STRING)
    private TraceOutcome outcome;
    private String notes;
    @ManyToOne(fetch = FetchType.LAZY)
    private Defect defect;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by")
    private User decidedBy;
    private Instant decidedAt;
}
