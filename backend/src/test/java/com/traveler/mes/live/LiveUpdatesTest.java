package com.traveler.mes.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.dashboard.DashboardPusher;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class LiveUpdatesTest extends IntegrationTest {
    @Autowired LiveSocketHandler handler;
    @Autowired DashboardPusher pusher;

    @NonNull
    private static final CloseStatus NORMAL = new CloseStatus(1000);

    LineFixture f;
    WebSocketSession client;
    final List<JsonNode> received = new ArrayList<>();

    @BeforeEach
    void connect() throws Exception {
        f = LineFixture.create(this);
        // A fake client: records what the server sends; every other call gets Mockito's defaults.
        WebSocketSession c = Nulls.require(mock(WebSocketSession.class, inv -> switch (inv.getMethod().getName()) {
            case "getId" -> "client-1";
            case "isOpen" -> true;
            case "sendMessage" -> {
                received.add(json.readTree(((TextMessage) inv.getArgument(0)).getPayload()));
                yield null;
            }
            default -> RETURNS_DEFAULTS.answer(inv);
        }), "mock session");
        client = c;
        handler.afterConnectionEstablished(c);
    }

    @AfterEach
    void disconnect() {
        handler.afterConnectionClosed(Nulls.require(client, "client"), NORMAL);
    }

    List<JsonNode> ofType(String type) {
        return received.stream().filter(m -> m.get("type").asText().equals(type)).toList();
    }

    @Test
    void committedUnitChangesArePushedOncePerTransactionWithTheFinalState() {
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        received.clear();

        f.scan(TECH, f.kitting, serial);     // touches the unit and changes its status in one transaction

        List<JsonNode> units = ofType("unit");
        assertThat(units).hasSize(1);
        assertThat(units.get(0).get("serial").asText()).isEqualTo(serial);
        assertThat(units.get(0).get("status").asText()).isEqualTo("IN_PROCESS");
        assertThat(units.get(0).get("station_code").asText()).isEqualTo("STN-01");
    }

    @Test
    void rejectedRequestsPushNothing() {
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        received.clear();
        post(TECH, "/api/v1/stations/" + f.harness + "/scan", Map.of("serial", serial)).error(409, "WRONG_STATION");
        assertThat(received).isEmpty();
    }

    @Test
    void defectsAndWorkOrdersArePushedToo() {
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        assertThat(ofType("work_order")).anySatisfy(m -> assertThat(m.get("status").asText()).isEqualTo("RELEASED"));
        received.clear();

        post(TECH, "/api/v1/units/" + serial + "/defects", Map.of("category", "Other", "description", "Scratch")).created();

        assertThat(ofType("defect")).singleElement()
                .satisfies(m -> assertThat(m.get("status").asText()).isEqualTo("OPEN"));
        assertThat(ofType("unit")).singleElement()
                .satisfies(m -> assertThat(m.get("status").asText()).isEqualTo("ON_HOLD"));
    }

    @Test
    void dashboardTotalsArePushedOnTheTimerOnlyWhenSomeoneIsListening() {
        f.releaseWorkOrder(2);
        received.clear();
        pusher.push();
        assertThat(ofType("dashboard")).singleElement()
                .satisfies(m -> assertThat(m.get("data").get("totals").get("wip").asInt()).isEqualTo(2));

        handler.afterConnectionClosed(Nulls.require(client, "client"), NORMAL);
        received.clear();
        pusher.push();
        assertThat(received).isEmpty();
    }

    @Test
    void handshakeNeedsASession() throws Exception {
        int status = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/ws/events"))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(401);
    }
}
