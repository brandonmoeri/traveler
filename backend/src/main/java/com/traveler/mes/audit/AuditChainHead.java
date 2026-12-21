package com.traveler.mes.audit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The last link of the audit chain. Single row (id = 1), locked by each committing writer. */
@Entity
@Table(name = "audit_chain_head")
@Getter @Setter @NoArgsConstructor
public class AuditChainHead {
    @Id
    private Integer id;
    private long lastSeq;
    private String lastHash;
}
