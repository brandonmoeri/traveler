package com.traveler.mes.auth;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter @Setter @NoArgsConstructor
public class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String username;
    private String displayName;
    @Enumerated(EnumType.STRING)
    private Role role;
    private String badgeId;
    /** BCrypt (via DelegatingPasswordEncoder, e.g. "{bcrypt}$2a$..."). Null = cannot sign in yet. */
    private String passwordHash;
    private boolean active = true;
    /** Failed sign-ins in a row; see {@link LoginThrottle}. */
    private int failedLogins;
    /** Sign-in is refused until then. */
    private Instant lockedUntil;

    public User(String username, String displayName, Role role) {
        this.username = username;
        this.displayName = displayName;
        this.role = role;
    }
}
