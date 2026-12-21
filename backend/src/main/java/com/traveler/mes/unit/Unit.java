package com.traveler.mes.unit;

import com.traveler.mes.routing.Routing;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.workorder.WorkOrder;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One serialized unit. Its location is always {@code currentStep.station}
 * ({@code currentStep} is null once complete or scrapped).
 *
 * <p>{@code rowVersion} is an optimistic lock: every mutation of a unit bumps {@code updatedAt},
 * so two tablets racing on the same unit cannot both succeed.
 */
@Entity
@Table(name = "units")
@Getter @Setter @NoArgsConstructor
public class Unit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String serial;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private WorkOrder workOrder;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Routing routing;
    @ManyToOne(fetch = FetchType.LAZY)
    private RoutingStep currentStep;
    @Enumerated(EnumType.STRING)
    private UnitStatus status;
    /** When the unit arrived at its current step (drives queue age). */
    private Instant stepEnteredAt;
    @Version
    private long rowVersion;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant completedAt;
}
