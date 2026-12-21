package com.traveler.mes.live;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** The handshake is an ordinary HTTP request, so it needs the same login session as the REST API. */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    @NonNull
    private final LiveSocketHandler handler;

    /** Extra origins allowed to connect; same-origin always works. Empty or unset: none. */
    @Nullable
    private final String[] allowedOrigins;

    WebSocketConfig(@NonNull LiveSocketHandler handler,
                    @Nullable @Value("${traveler.web.allowed-origins:}") String[] allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerWebSocketHandlers(@NonNull WebSocketHandlerRegistry registry) {
        var reg = registry.addHandler(handler, "/ws/events");
        String[] origins = allowedOrigins;
        if (origins != null && origins.length > 0) reg.setAllowedOriginPatterns(origins);
    }
}
