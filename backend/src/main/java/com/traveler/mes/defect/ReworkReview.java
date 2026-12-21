package com.traveler.mes.defect;

import com.traveler.mes.auth.User;
import com.traveler.mes.execution.PartInstall;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One part a technician must keep or remove before a reworked unit can be worked again. */
@Entity
@Table(name = "rework_reviews")
@Getter @Setter @NoArgsConstructor
public class ReworkReview {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Defect defect;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private PartInstall partInstall;
    /** Null while pending. */
    @Enumerated(EnumType.STRING)
    private ReworkDecision decision;
    private String reason;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by")
    private User decidedBy;
    private Instant decidedAt;
}
