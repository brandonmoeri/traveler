package com.traveler.mes.auth;

import com.traveler.mes.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AuthController {
    private final AuthenticationManager authManager;
    private final SecurityContextRepository contextRepository;
    private final UserRepository users;
    private final UserService userService;
    private final LoginThrottle throttle;

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

    public record Me(Long id, String username, String displayName, Role role) {
        static Me of(User u) {
            return new Me(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole());
        }
    }

    public record Csrf(String headerName, String token) {}

    @PostMapping("/auth/login")
    Me login(@Valid @RequestBody LoginRequest req, HttpServletRequest request, HttpServletResponse response) {
        throttle.checkNotLocked(req.username());
        Authentication auth;
        try {
            auth = authManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(req.username(), req.password()));
        } catch (AuthenticationException e) {
            throttle.onFailure(req.username());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Wrong username or password.");
        }
        throttle.onSuccess(auth.getName());
        HttpSession existing = request.getSession(false);
        if (existing != null) request.changeSessionId(); // session fixation
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        return Me.of(users.findByUsername(auth.getName()).orElseThrow());
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/auth/me")
    Me me(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User me) {
        return Me.of(me);
    }

    /** Loads the CSRF token so its cookie is set; the SPA calls this once before its first write. */
    @GetMapping("/auth/csrf")
    Csrf csrf(CsrfToken token) {
        return new Csrf(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/auth/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User me,
                        @Valid @RequestBody UserService.ChangePasswordRequest req) {
        userService.changeOwnPassword(me, req);
    }

    // ------------------------------------------------------------------ admin: users
    @GetMapping("/users")
    List<UserService.UserView> users(@Actor(Role.ADMIN) User admin) {
        return userService.list();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    UserService.UserView create(@Actor(Role.ADMIN) User admin, @Valid @RequestBody UserService.CreateUserRequest req) {
        return userService.create(req, admin);
    }

    @PutMapping("/users/{id}")
    UserService.UserView update(@Actor(Role.ADMIN) User admin, @PathVariable Long id,
                                @Valid @RequestBody UserService.UpdateUserRequest req) {
        return userService.update(id, req, admin);
    }

    @PostMapping("/users/{id}/password")
    UserService.UserView setPassword(@Actor(Role.ADMIN) User admin, @PathVariable Long id,
                                     @Valid @RequestBody UserService.SetPasswordRequest req) {
        return userService.setPassword(id, req, admin);
    }
}
