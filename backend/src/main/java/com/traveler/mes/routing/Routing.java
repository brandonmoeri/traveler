package com.traveler.mes.routing;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.Product;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The ordered steps a product follows. Only DRAFT routings may change. */
@Entity
@Table(name = "routings")
@Getter @Setter @NoArgsConstructor
public class Routing {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Product product;
    private int version;
    @Enumerated(EnumType.STRING)
    private RoutingStatus status;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by")
    private User createdBy;
    private Instant createdAt;
    private Instant releasedAt;
    /** Rework dispositions allowed per unit before only use-as-is or scrap remain. */
    private int maxReworkLoops = 3;

    @OneToMany(mappedBy = "routing", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seq")
    private List<RoutingStep> steps = new ArrayList<>();

    public void addStep(RoutingStep step) {
        step.setRouting(this);
        step.setSeq(steps.size() + 1);
        steps.add(step);
    }

    public RoutingStep firstStep() {
        return steps.isEmpty() ? null : steps.get(0);
    }

    /** The step after {@code step}, or empty when {@code step} is the last one. */
    public Optional<RoutingStep> stepAfter(RoutingStep step) {
        return steps.stream().filter(s -> s.getSeq() > step.getSeq()).findFirst();
    }
}
