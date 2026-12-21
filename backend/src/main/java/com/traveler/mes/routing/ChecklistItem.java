package com.traveler.mes.routing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "step_checklist_items")
@Getter @Setter @NoArgsConstructor
public class ChecklistItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "routing_step_id")
    private RoutingStep step;
    private int seq;
    private String text;
    private boolean required = true;
}
