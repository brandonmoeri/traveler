package com.traveler.mes.lot;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.PartNumber;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A received batch of one part number. Parts can only be installed from known, ACTIVE lots. */
@Entity
@Table(name = "lots")
@Getter @Setter @NoArgsConstructor
public class Lot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private PartNumber partNumber;
    private String lotNumber;
    private String supplier;
    private LocalDate receivedDate;
    @Enumerated(EnumType.STRING)
    private LotStatus status;
    private String quarantineReason;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "quarantined_by")
    private User quarantinedBy;
    private Instant quarantinedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;
    private Instant createdAt;
}
