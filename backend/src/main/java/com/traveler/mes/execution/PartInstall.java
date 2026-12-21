package com.traveler.mes.execution;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.PartNumber;
import com.traveler.mes.unit.Unit;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Genealogy record: a part (pn + lot [+ serial]) installed in a unit. Removal is recorded, never deleted. */
@Entity
@Table(name = "part_installs")
@Getter @Setter @NoArgsConstructor
public class PartInstall {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Unit unit;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private StepExecution execution;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private PartNumber partNumber;
    private String lotNumber;
    private String partSerial;
    private int qty;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "installed_by")
    private User installedBy;
    private Instant installedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "removed_by")
    private User removedBy;
    private Instant removedAt;
    private String removedReason;

    public boolean isActive() {
        return removedAt == null;
    }
}
