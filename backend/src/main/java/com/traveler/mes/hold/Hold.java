package com.traveler.mes.hold;

import com.traveler.mes.auth.User;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Holds stack: a unit is ON_HOLD while any of its holds is active (not released). */
@Entity
@Table(name = "holds")
@Getter @Setter @NoArgsConstructor
public class Hold {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @Enumerated(EnumType.STRING)
    private HoldSource source;
    private Long defectId;
    private Long traceActionId;
    private String reason;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "placed_by")
    private User placedBy;
    private Instant placedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "released_by")
    private User releasedBy;
    private Instant releasedAt;
    private String releaseNotes;

    public boolean isActive() {
        return releasedAt == null;
    }
}
