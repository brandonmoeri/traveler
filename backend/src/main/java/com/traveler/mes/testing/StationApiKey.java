package com.traveler.mes.testing;

import com.traveler.mes.auth.User;
import com.traveler.mes.reference.Station;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Only the SHA-256 hash of the key is stored; the key itself is shown once, when issued. */
@Entity
@Table(name = "station_api_keys")
@Getter @Setter @NoArgsConstructor
public class StationApiKey {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Station station;
    private String keyPrefix;
    private String keyHash;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by")
    private User createdBy;
    private Instant createdAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revoked_by")
    private User revokedBy;
    private Instant revokedAt;
}
