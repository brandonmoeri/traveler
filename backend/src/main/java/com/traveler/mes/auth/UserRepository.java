package com.traveler.mes.auth;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);

    /** Atomic, so concurrent wrong guesses all count. */
    @Modifying
    @Query("update User u set u.failedLogins = u.failedLogins + 1 where u.username = :username")
    int countFailedLogin(String username);

    /** Locks the user if the count reached {@code max}; returns 1 only for the call that locked it. */
    @Modifying
    @Query("update User u set u.failedLogins = 0, u.lockedUntil = :until "
            + "where u.username = :username and u.failedLogins >= :max")
    int lockIfReached(String username, int max, Instant until);

    @Modifying
    @Query("update User u set u.failedLogins = 0, u.lockedUntil = null "
            + "where u.username = :username and (u.failedLogins > 0 or u.lockedUntil is not null)")
    int clearFailedLogins(String username);
}
