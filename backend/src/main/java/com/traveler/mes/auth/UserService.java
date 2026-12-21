package com.traveler.mes.auth;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class UserService {
    public static final int MIN_PASSWORD = 8;

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    /** {@code lockedUntil}: set while (or since) sign-in was locked by failed attempts; a password reset clears it. */
    public record UserView(Long id, String username, String displayName, Role role, String badgeId, boolean active,
                           boolean hasPassword, Instant lockedUntil) {
        static UserView of(User u) {
            return new UserView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.getBadgeId(),
                    u.isActive(), u.getPasswordHash() != null, u.getLockedUntil());
        }
    }

    public record CreateUserRequest(@NotBlank @Size(max = 64) @Pattern(regexp = "[a-z0-9._-]+",
            message = "lowercase letters, digits, '.', '_' or '-'") String username,
                                    @NotBlank @Size(max = 128) String displayName, @NotNull Role role,
                                    @Size(max = 64) String badgeId,
                                    @NotBlank @Size(min = MIN_PASSWORD, max = 128) String password) {}

    public record UpdateUserRequest(@NotBlank @Size(max = 128) String displayName, @NotNull Role role,
                                    @Size(max = 64) String badgeId, @NotNull Boolean active) {}

    public record SetPasswordRequest(@NotBlank @Size(min = MIN_PASSWORD, max = 128) String password) {}

    public record ChangePasswordRequest(@NotBlank String currentPassword,
                                        @NotBlank @Size(min = MIN_PASSWORD, max = 128) String newPassword) {}

    @Transactional(readOnly = true)
    public List<UserView> list() {
        return users.findAll(Sort.by("username")).stream().map(UserView::of).toList();
    }

    public UserView create(CreateUserRequest req, User admin) {
        if (users.findByUsername(req.username()).isPresent()) {
            throw ApiException.conflict("DUPLICATE", "User " + req.username() + " already exists.");
        }
        User u = new User(req.username(), req.displayName(), req.role());
        u.setBadgeId(blankToNull(req.badgeId()));
        u.setPasswordHash(encoder.encode(req.password()));
        users.save(u);
        audit.record(admin, "user", u.getId(), "created", Map.of("username", u.getUsername(), "role", u.getRole()));
        return UserView.of(u);
    }

    public UserView update(Long id, UpdateUserRequest req, User admin) {
        User u = user(id);
        if (u.getId().equals(admin.getId()) && (!req.active() || req.role() != Role.ADMIN)) {
            throw ApiException.conflict("SELF_LOCKOUT", "You cannot deactivate yourself or remove your own admin role.");
        }
        u.setDisplayName(req.displayName());
        u.setRole(req.role());
        u.setBadgeId(blankToNull(req.badgeId()));
        u.setActive(req.active());
        audit.record(admin, "user", u.getId(), "updated", Map.of("role", u.getRole(), "active", u.isActive()));
        return UserView.of(u);
    }

    /** Admin reset. */
    public UserView setPassword(Long id, SetPasswordRequest req, User admin) {
        User u = user(id);
        u.setPasswordHash(encoder.encode(req.password()));
        u.setFailedLogins(0);
        u.setLockedUntil(null); // the reset is also how an admin unlocks someone
        audit.record(admin, "user", u.getId(), "password_reset", Map.of());
        return UserView.of(u);
    }

    /** Self-service. */
    public void changeOwnPassword(User me, ChangePasswordRequest req) {
        User u = user(me.getId());
        if (u.getPasswordHash() == null || !encoder.matches(req.currentPassword(), u.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Current password is wrong.");
        }
        u.setPasswordHash(encoder.encode(req.newPassword()));
        audit.record(u, "user", u.getId(), "password_changed", Map.of());
    }

    private User user(Long id) {
        return Nulls.find(users, id, () -> ApiException.notFound("USER_NOT_FOUND", "User " + id + " not found."));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
