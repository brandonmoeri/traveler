package com.traveler.mes.execution;

import com.traveler.mes.auth.User;
import com.traveler.mes.routing.ChecklistItem;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "checklist_results")
@Getter @Setter @NoArgsConstructor
public class ChecklistResult {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private StepExecution execution;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private ChecklistItem item;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "checked_by")
    private User checkedBy;
    private Instant checkedAt;
}
