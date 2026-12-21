package com.traveler.mes.audit;

import com.traveler.mes.auth.User;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Append-only, hash-chained. Written in the same transaction as the change it records; {@code seq},
 * {@code prevHash} and {@code hash} are assigned just before commit ({@link AuditService}).
 */
@Entity
@Table(name = "audit_log")
@Getter @NoArgsConstructor
public class AuditEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Instant at;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_id", insertable = false, updatable = false)
    private User actor;
    @Column(name = "actor_id")
    private Long actorId;
    private String entityType;
    private Long entityId;
    private String action;
    private String data;
    @Setter(AccessLevel.PACKAGE)
    private Long seq;
    @Setter(AccessLevel.PACKAGE)
    private String prevHash;
    @Setter(AccessLevel.PACKAGE)
    private String hash;

    AuditEntry(Instant at, Long actorId, String entityType, Long entityId, String action, String data) {
        this.at = at;
        this.actorId = actorId;
        this.entityType = entityType;
        this.entityId = entityId;
        this.action = action;
        this.data = data;
    }
}
