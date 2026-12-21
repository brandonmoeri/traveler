package com.traveler.mes.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.traveler.mes.auth.Actor;
import io.swagger.v3.core.jackson.ModelResolver;
import com.traveler.mes.auth.SecurityConfig;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;

/**
 * The OpenAPI 3 description served at {@code /v3/api-docs} (Swagger UI at {@code /swagger-ui.html}).
 * The frontend's TypeScript client is generated from it.
 *
 * <ul>
 *   <li>The {@code @Actor User} parameter is resolved from the session, so it is left out of the spec. Its roles
 *       are published instead, as {@code x-roles} and a "Roles:" line in each operation's description.</li>
 *   <li>Security mirrors {@link SecurityConfig}: everything needs the session cookie except login and the CSRF
 *       call (public) and test-result ingest (station API key).</li>
 * </ul>
 */
@Configuration
public class OpenApiConfig {
    static final String SESSION = "session";
    static final String STATION_KEY = "stationKey";
    private static final String TEST_RESULTS = "/api/v1/test-results";

    static {
        SpringDocUtils.getConfig().addAnnotationsToIgnore(Actor.class);
    }

    @Bean
    OpenAPI travelerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Traveler MES API")
                        .version("v1")
                        .description("""
                                Backend for the Traveler MES: build, test, defect and lot-trace workflows.

                                **Sign in:** call `GET /api/v1/auth/csrf` (sets the `XSRF-TOKEN` cookie), then \
                                `POST /api/v1/auth/login`. The session cookie authenticates later calls. Every write \
                                sends the cookie's value in the `X-XSRF-TOKEN` header; Swagger UI does this for you.

                                JSON is snake_case, except the test-station payload on `POST /api/v1/test-results` \
                                (camelCase, schema v1). Errors are `{code, message, details[]}`.

                                Live updates use the WebSocket `/ws/events`, which OpenAPI does not describe; see \
                                the backend README."""))
                .components(new Components()
                        .addSecuritySchemes(SESSION, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE).name("JSESSIONID")
                                .description("Session cookie from POST /api/v1/auth/login."))
                        .addSecuritySchemes(STATION_KEY, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.HEADER).name("X-Api-Key")
                                .description("Test-station API key (admin issues it per station).")))
                .servers(List.of(new Server().url("/").description("Same origin as the frontend")))
                .addSecurityItem(new SecurityRequirement().addList(SESSION));
    }

    /**
     * Builds schemas with the app's Jackson settings, so property names are the wire names (snake_case, or
     * camelCase where a DTO says so with {@code @JsonNaming}). A copy, because swagger registers a module on it.
     */
    @Bean
    ModelResolver wireNameModelResolver(ObjectMapper json) {
        return new ModelResolver(json.copy());
    }

    /**
     * Stable names for generated clients: tag = controller ({@code LotController} → {@code Lot}), operationId =
     * method + controller ({@code quarantineLot}). springdoc's default suffixes ({@code get_3}) depend on scan order.
     * Also publishes the roles that {@code @Actor} enforces on each endpoint.
     */
    @Bean
    OperationCustomizer operationNamesAndRoles() {
        return (operation, handler) -> {
            String controller = handler.getBeanType().getSimpleName().replaceFirst("Controller$", "");
            operation.setTags(List.of(controller));
            operation.setOperationId(handler.getMethod().getName() + controller);
            for (MethodParameter p : handler.getMethodParameters()) {
                Actor actor = p.getParameterAnnotation(Actor.class);
                if (actor == null) continue;
                List<String> roles = Arrays.stream(actor.value()).map(Enum::name).toList();
                operation.addExtension("x-roles", roles);
                String line = "**Roles:** " + String.join(", ", roles);
                operation.setDescription(operation.getDescription() == null ? line : operation.getDescription() + "\n\n" + line);
            }
            return operation;
        };
    }

    /** Public and station-key endpoints override the global session requirement. */
    @Bean
    OpenApiCustomizer endpointSecurity() {
        Set<String> publicPosts = Arrays.stream(SecurityConfig.PUBLIC_POSTS)
                .filter(p -> !p.equals(TEST_RESULTS)).collect(Collectors.toSet());
        return api -> {
            if (api.getPaths() == null) return;
            api.getPaths().forEach((path, item) -> {
                if (publicPosts.contains(path)) setSecurity(item.getPost(), List.of());
                if (path.equals("/api/v1/auth/csrf")) setSecurity(item.getGet(), List.of());
                if (path.equals(TEST_RESULTS)) {
                    setSecurity(item.getPost(), List.of(new SecurityRequirement().addList(STATION_KEY)));
                }
            });
        };
    }

    private static void setSecurity(Operation op, List<SecurityRequirement> security) {
        if (op != null) op.setSecurity(security);
    }
}
