package com.traveler.mes.execution;

import com.traveler.mes.auth.User;
import com.traveler.mes.routing.LimitResult;
import com.traveler.mes.routing.MeasurementSpec;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Every reading is kept; the latest per spec within an execution is the one that counts. */
@Entity
@Table(name = "measurements")
@Getter @Setter @NoArgsConstructor
public class Measurement {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private StepExecution execution;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private MeasurementSpec spec;
    private double measuredValue;
    /** Within hard limits (result != FAIL). */
    private boolean inSpec;
    @Enumerated(EnumType.STRING)
    private LimitResult result;
    /** Set when a use-as-is disposition accepted this out-of-limit reading. */
    private Long waivedByDefectId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recorded_by")
    private User recordedBy;
    private Instant recordedAt;
}
