package com.traveler.mes.routing;

import com.traveler.mes.reference.Station;
import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "routing_steps")
@Getter @Setter @NoArgsConstructor
public class RoutingStep {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Routing routing;
    private int seq;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Station station;
    private String name;
    private String instructions;
    @Column(name = "is_test")
    private boolean test;

    @OneToMany(mappedBy = "step", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seq")
    private List<ChecklistItem> checklist = new ArrayList<>();

    @OneToMany(mappedBy = "step", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<StepPartReq> partReqs = new ArrayList<>();

    @OneToMany(mappedBy = "step", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<MeasurementSpec> measurementSpecs = new ArrayList<>();
}
