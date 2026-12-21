package com.traveler.mes.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.traveler.mes.common.ApiError;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * v1 login: username + password for everyone, server-side session (JSESSIONID cookie).
 *
 * <ul>
 *   <li>CSRF: the token is in the readable {@code XSRF-TOKEN} cookie; the SPA echoes it in {@code X-XSRF-TOKEN}.
 *       {@code GET /auth/csrf} makes sure the cookie is set.</li>
 *   <li>{@code POST /test-results} is authenticated by the station's API key, not a session, so it is
 *       exempt from session auth and CSRF.</li>
 *   <li>Role checks live on each endpoint ({@link Actor}); here every other request just needs a session.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {
    public static final String[] PUBLIC_POSTS = {"/api/v1/auth/login", "/api/v1/test-results"};
    /** OpenAPI spec and Swagger UI (springdoc). Off when {@code API_DOCS_ENABLED=false}. */
    static final String[] API_DOCS = {"/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"};
    /** Liveness and readiness probes (no details). Every other actuator endpoint is off. */
    static final String[] HEALTH = {"/actuator/health", "/actuator/health/**"};

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, ObjectMapper json) throws Exception {
        http
                .csrf(c -> c
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers("/api/v1/test-results"))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST, PUBLIC_POSTS).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.GET, API_DOCS).permitAll()
                        .requestMatchers(HttpMethod.GET, HEALTH).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> write(res, json, 401,
                                new ApiError("UNAUTHENTICATED", "Sign in first.", List.of())))
                        .accessDeniedHandler((req, res, ex) -> write(res, json, 403,
                                new ApiError("FORBIDDEN", "Request refused (missing or invalid CSRF token).", List.of()))))
                .securityContext(sc -> sc.securityContextRepository(securityContextRepository()))
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable());
        return http.build();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    private static void write(HttpServletResponse res, ObjectMapper json, int status, ApiError body) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(res.getOutputStream(), body);
    }
}
