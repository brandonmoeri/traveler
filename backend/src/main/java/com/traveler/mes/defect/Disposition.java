package com.traveler.mes.defect;

import com.traveler.mes.auth.User;
import com.traveler.mes.routing.RoutingStep;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "dispositions")
@Getter @Setter @NoArgsConstructor
public class Disposition {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    private Defect defect;
    @Enumerated(EnumType.STRING)
    private DispositionDecision decision;
    @ManyToOne(fetch = FetchType.LAZY)
    private RoutingStep reworkToStep;
    private String notes;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "decided_by")
    private User decidedBy;
    private Instant decidedAt;
}
