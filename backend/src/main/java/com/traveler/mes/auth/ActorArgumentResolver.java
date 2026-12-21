package com.traveler.mes.auth;

import org.springframework.lang.Nullable;
import org.springframework.lang.NonNull;
import com.traveler.mes.common.ApiException;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Resolves the signed-in {@link User} (from the Spring Security session) and enforces the endpoint's roles.
 * The user is re-read per request, so deactivation and role changes apply immediately.
 */
@Component
@RequiredArgsConstructor
public class ActorArgumentResolver implements HandlerMethodArgumentResolver {
    private final UserRepository users;

    @Override
    public boolean supportsParameter(@NonNull MethodParameter parameter) {
        return parameter.hasParameterAnnotation(Actor.class) && parameter.getParameterType() == User.class;
    }

    @Override
    public Object resolveArgument(@NonNull MethodParameter parameter, @Nullable ModelAndViewContainer mav,
                                  @NonNull NativeWebRequest request, @Nullable WebDataBinderFactory binderFactory) {
        User user = current().orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Sign in first."));
        Actor actorAnnotation = parameter.getParameterAnnotation(Actor.class);
        if (actorAnnotation == null) {
            throw new IllegalStateException("@Actor missing on " + parameter); // supportsParameter checked it
        }
        Role[] allowed = actorAnnotation.value();
        if (Arrays.stream(allowed).noneMatch(r -> r == user.getRole())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Your role (" + user.getRole() + ") cannot do this.");
        }
        return user;
    }

    /** The active user behind the current request's authentication, if any. */
    public java.util.Optional<User> current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return java.util.Optional.empty();
        }
        return users.findByUsername(auth.getName()).filter(u -> u.isActive());
    }
}
