package com.traveler.mes.trace;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.PartNumber;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A bulk hold on every selected unit containing one part lot. OPEN until each unit is resolved. */
@Entity
@Table(name = "trace_actions")
@Getter @Setter @NoArgsConstructor
public class TraceAction {
    public enum Status { OPEN, CLOSED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String traceNumber;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private PartNumber partNumber;
    private String lotNumber;
    /** Set when the trace was started by quarantining the lot. */
    @ManyToOne(fetch = FetchType.LAZY)
    private com.traveler.mes.lot.Lot lot;
    private String reason;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int unitCount;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by")
    private User createdBy;
    private Instant createdAt;

    @OneToMany(mappedBy = "traceAction", cascade = CascadeType.ALL)
    @OrderBy("id")
    private List<TraceActionUnit> units = new ArrayList<>();
}
