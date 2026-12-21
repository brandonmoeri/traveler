package com.traveler.mes.workorder;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.Product;
import com.traveler.mes.routing.Routing;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "work_orders")
@Getter @Setter @NoArgsConstructor
public class WorkOrder {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String woNumber;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Product product;
    /** Pinned at release (null while DRAFT): later routing versions never affect this work order. */
    @ManyToOne(fetch = FetchType.LAZY)
    private Routing routing;
    private int quantity;
    @Enumerated(EnumType.STRING)
    private WorkOrderStatus status;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;
    private Instant createdAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "released_by")
    private User releasedBy;
    private Instant releasedAt;
    /** Closed early by an engineer: queued units were cancelled; units in progress finish normally. */
    private boolean closedEarly;
    /** Who closed or cancelled it; null when it closed automatically. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by")
    private User closedBy;
    private Instant closedAt;
    private String closeReason;
    private Long lineId = 1L;
}
