package com.traveler.mes.auth;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.common.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locks a username after {@code traveler.auth.max-failures} failed sign-ins in a row, for
 * {@code traveler.auth.lockout} (decision #6). Kept in the database, so it holds across restarts and
 * instances. A successful sign-in clears the count; an admin password reset also clears the lock.
 * Unknown usernames are not tracked and keep getting {@code INVALID_CREDENTIALS}.
 */
@Service
@RequiredArgsConstructor
public class LoginThrottle {
    private final UserRepository users;
    private final AuditService audit;
    private final AuthProperties props;
    private final Clock clock;

    /** Before checking the password: a locked user gets 429 whatever the password. */
    @Transactional(readOnly = true)
    public void checkNotLocked(String username) {
        Instant now = Instant.now(clock);
        users.findByUsername(username)
                .map(User::getLockedUntil)
                .filter(until -> until.isAfter(now))
                .ifPresent(until -> {
                    long minutes = Math.max(1, (Duration.between(now, until).getSeconds() + 59) / 60);
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                            "Too many failed sign-ins. Try again in " + minutes + (minutes == 1 ? " minute" : " minutes")
                                    + ", or ask an admin to reset your password.");
                });
    }

    /** Commits on its own: the failed login itself rolls nothing back, but the count must stick. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onFailure(String username) {
        if (users.countFailedLogin(username) == 0) return; // unknown username
        Instant until = Instant.now(clock).plus(props.lockout());
        if (users.lockIfReached(username, props.maxFailures(), until) == 1) {
            users.findByUsername(username).ifPresent(u -> audit.record(null, "user", u.getId(), "locked",
                    Map.of("failed_logins", props.maxFailures(), "until", until.toString())));
        }
    }

    @Transactional
    public void onSuccess(String username) {
        users.clearFailedLogins(username);
    }
}
