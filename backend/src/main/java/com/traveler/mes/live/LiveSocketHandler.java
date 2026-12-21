package com.traveler.mes.live;

import org.springframework.lang.NonNull;
import com.traveler.mes.common.Nulls;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * {@code /ws/events}: server-to-client only. Each message is a small JSON object with a {@code type}
 * ({@code unit}, {@code defect}, {@code work_order}, {@code dashboard}). Clients refetch what they need.
 * A slow client is dropped (send time or buffer limit exceeded) rather than slowing the others.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveSocketHandler extends TextWebSocketHandler {
    static final int SEND_TIME_LIMIT_MS = 5_000;
    static final int BUFFER_LIMIT_BYTES = 256 * 1024;

    /** Sent to a client dropped for being too slow (or after a send error). */
    @NonNull
    private static final CloseStatus DROPPED = new CloseStatus(4500, "Client too slow or unreachable");

    private final ObjectMapper json;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    @Override
    public void afterConnectionEstablished(@NonNull WebSocketSession session) {
        sessions.add(new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES,
                ConcurrentWebSocketSessionDecorator.OverflowStrategy.TERMINATE));
    }

    @Override
    public void afterConnectionClosed(@NonNull WebSocketSession session, @NonNull CloseStatus status) {
        sessions.removeIf(s -> s.getId().equals(session.getId()));
    }

    public boolean hasClients() {
        return !sessions.isEmpty();
    }

    public int clientCount() {
        return sessions.size();
    }

    public void broadcast(Object message) {
        if (sessions.isEmpty()) return;
        TextMessage text;
        try {
            text = new TextMessage(Nulls.require(json.writeValueAsString(message), "live message JSON"));
        } catch (JsonProcessingException e) {
            log.warn("Could not serialize live message {}", message, e);
            return;
        }
        for (WebSocketSession s : sessions) {
            try {
                if (s.isOpen()) s.sendMessage(text);
                else sessions.remove(s);
            } catch (IOException | RuntimeException e) {
                log.debug("Dropping live client {}: {}", s.getId(), e.toString());
                sessions.remove(s);
                try { s.close(DROPPED); } catch (IOException ignored) { }
            }
        }
    }
}
