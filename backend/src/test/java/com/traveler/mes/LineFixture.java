package com.traveler.mes;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A small line, created through the admin API:
 *
 * <pre>
 *  step 1  STN-01 Kitting     checklist: "Kit verified"
 *  step 2  STN-02 Harness     checklist: "Harness routed", "Photo taken" (optional)
 *                             parts: 100-2231 x1 (lot), 100-2240 x2 (lot), 200-0042 x1 (lot + serial)
 *                             measurements: Continuity hard 0–1 ohm, warn above 0.8 (required),
 *                                           Torque 4–6 Nm (optional)
 *  step 3  STN-04 Pack-out    checklist: "Packed"
 * </pre>
 * STN-03 TVAC is a TEST station, used by {@link #releaseTestRouting()}.
 */
public class LineFixture {
    public long kitting, harness, tvac, packout;
    public long harnessPn, connectorPn, avionicsPn;
    public long productId, routingId;

    public static final String HARNESS = "100-2231";
    public static final String CONNECTOR = "100-2240";
    public static final String AVIONICS = "200-0042";

    private final IntegrationTest t;

    LineFixture(IntegrationTest t) {
        this.t = t;
    }

    public static LineFixture create(IntegrationTest t) {
        LineFixture f = new LineFixture(t);
        f.kitting = f.station("STN-01", "Kitting", "KITTING");
        f.harness = f.station("STN-02", "Harness Install", "ASSEMBLY");
        f.tvac = f.station("STN-03", "TVAC", "TEST");
        f.packout = f.station("STN-04", "Pack-out", "PACKOUT");
        f.harnessPn = f.part(HARNESS, "Harness A", "LOT");
        f.connectorPn = f.part(CONNECTOR, "Connector", "LOT");
        f.avionicsPn = f.part(AVIONICS, "Avionics board", "LOT_AND_SERIAL");
        f.receiveLots();
        f.productId = t.post(IntegrationTest.ADMIN, "/api/v1/products",
                Map.of("pn", "SAT-1", "name", "Satellite bus", "serial_prefix", "SAT")).created().get("id").asLong();
        f.routingId = f.draftRouting(f.defaultSteps());
        t.post(IntegrationTest.ADMIN, "/api/v1/routings/" + f.routingId + "/release", null).ok();
        return f;
    }

    public long station(String code, String name, String kind) {
        return t.post(IntegrationTest.ADMIN, "/api/v1/stations", Map.of("code", code, "name", name, "kind", kind))
                .created().get("id").asLong();
    }

    public long part(String pn, String description, String tracking) {
        return t.post(IntegrationTest.ADMIN, "/api/v1/part-numbers",
                Map.of("pn", pn, "description", description, "tracking", tracking)).created().get("id").asLong();
    }

    /** Lot numbers the tests install from; each is received (ACTIVE) for every fixture part. */
    public static final List<String> LOTS = List.of("L1", "L2", "L3", "L5521", "L5530", "L6000", "L9000", "L0907");

    void receiveLots() {
        for (long pn : List.of(harnessPn, connectorPn, avionicsPn)) {
            for (String lot : LOTS) {
                t.jdbc.update("insert into lots (part_number_id, lot_number, supplier, received_date, status, created_at) "
                        + "values (?, ?, 'Test supplier', date '2026-12-14', 'ACTIVE', current_timestamp)", pn, lot);
            }
        }
    }

    /** Creates a draft routing for the product with the given steps; returns its id. */
    public long draftRouting(List<Map<String, Object>> steps) {
        long id = t.post(IntegrationTest.ADMIN, "/api/v1/routings", Map.of("product_id", productId))
                .created().get("id").asLong();
        t.put(IntegrationTest.ADMIN, "/api/v1/routings/" + id, Map.of("steps", steps)).ok();
        return id;
    }

    public List<Map<String, Object>> defaultSteps() {
        List<Map<String, Object>> steps = new ArrayList<>();
        steps.add(step(kitting, "Kit", false, List.of(Map.of("text", "Kit verified")), List.of(), List.of()));
        steps.add(step(harness, "Harness install", false,
                List.of(Map.of("text", "Harness routed"), Map.of("text", "Photo taken", "required", false)),
                List.of(Map.of("part_number_id", harnessPn, "qty", 1),
                        Map.of("part_number_id", connectorPn, "qty", 2),
                        Map.of("part_number_id", avionicsPn, "qty", 1)),
                List.of(Map.of("name", "Continuity", "unit", "ohm", "min", 0.0, "max", 1.0, "warn_max", 0.8),
                        Map.of("name", "Torque", "unit", "Nm", "min", 4.0, "max", 6.0, "required", false))));
        steps.add(step(packout, "Pack", false, List.of(Map.of("text", "Packed")), List.of(), List.of()));
        return steps;
    }

    public static Map<String, Object> step(long stationId, String name, boolean test, List<?> checklist,
                                           List<?> parts, List<?> measurements) {
        return Map.of("station_id", stationId, "name", name, "test", test, "checklist", checklist,
                "parts", parts, "measurements", measurements);
    }

    // ------------------------------------------------------------------ production helpers
    /** Creates a DRAFT work order; returns its JSON. */
    public JsonNode draftWorkOrder(int qty) {
        return t.post(IntegrationTest.ENGINEER, "/api/v1/work-orders",
                Map.of("product_id", productId, "quantity", qty)).created();
    }

    /** Creates and releases a work order (units and serials are created at release); returns its JSON. */
    public JsonNode releaseWorkOrder(int qty) {
        long id = draftWorkOrder(qty).get("id").asLong();
        return t.post(IntegrationTest.ENGINEER, "/api/v1/work-orders/" + id + "/release", null).ok();
    }

    public JsonNode scan(String as, long stationId, String serial) {
        return t.post(as, "/api/v1/stations/" + stationId + "/scan", Map.of("serial", serial)).ok();
    }

    /** Ticks every checklist item of an execution. */
    public JsonNode checkAll(String as, JsonNode execution) {
        JsonNode last = execution;
        for (JsonNode item : execution.get("checklist")) {
            last = t.put(as, "/api/v1/executions/" + execution.get("execution_id").asLong() + "/checklist/"
                    + item.get("item_id").asLong(), Map.of("checked", true)).ok();
        }
        return last;
    }

    public IntegrationTest.Response install(String as, long executionId, String barcode) {
        return t.post(as, "/api/v1/executions/" + executionId + "/parts", Map.of("barcode", barcode));
    }

    public IntegrationTest.Response measure(String as, long executionId, long specId, double value) {
        return t.post(as, "/api/v1/executions/" + executionId + "/measurements",
                Map.of("spec_id", specId, "value", value));
    }

    public IntegrationTest.Response complete(String as, long executionId) {
        return t.post(as, "/api/v1/executions/" + executionId + "/complete", null);
    }

    /** Does everything step 2 needs (with this avionics serial) and completes it. */
    public JsonNode doHarnessStep(String serial, String avionicsSerial) {
        JsonNode ex = scan(IntegrationTest.TECH, harness, serial);
        long id = ex.get("execution_id").asLong();
        checkAll(IntegrationTest.TECH, ex);
        install(IntegrationTest.TECH, id, HARNESS + "|L5521").ok();
        install(IntegrationTest.TECH, id, CONNECTOR + "|L5530").ok();
        install(IntegrationTest.TECH, id, CONNECTOR + "|L5530").ok();
        install(IntegrationTest.TECH, id, AVIONICS + "|L0907|" + avionicsSerial).ok();
        measure(IntegrationTest.TECH, id, specId(ex, "Continuity"), 0.4).ok();
        return complete(IntegrationTest.TECH, id).ok();
    }

    /** Scans, ticks the checklist and completes a step with no parts or measurements. */
    public JsonNode doSimpleStep(long stationId, String serial) {
        JsonNode ex = scan(IntegrationTest.TECH, stationId, serial);
        checkAll(IntegrationTest.TECH, ex);
        return complete(IntegrationTest.TECH, ex.get("execution_id").asLong()).ok();
    }

    /** Releases v2: Kit (STN-01) → TVAC test (STN-03) → Pack (STN-04). New work orders use it. */
    public long releaseTestRouting() {
        long v2 = t.post(IntegrationTest.ADMIN, "/api/v1/routings/" + routingId + "/new-version", null).created()
                .get("id").asLong();
        t.put(IntegrationTest.ADMIN, "/api/v1/routings/" + v2, Map.of("steps", List.of(
                step(kitting, "Kit", false, List.of(Map.of("text", "Kit verified")), List.of(), List.of()),
                step(tvac, "TVAC", true, List.of(), List.of(), List.of()),
                step(packout, "Pack", false, List.of(Map.of("text", "Packed")), List.of(), List.of())))).ok();
        t.post(IntegrationTest.ADMIN, "/api/v1/routings/" + v2 + "/release", null).ok();
        return v2;
    }

    /** Issues an API key for a station and returns the plaintext key. */
    public String issueKey(long stationId) {
        return t.post(IntegrationTest.ADMIN, "/api/v1/stations/" + stationId + "/api-keys", null).created()
                .get("key").asText();
    }

    /** A schema-v1 test result payload (camelCase). */
    public static Map<String, Object> result(String eventId, String stationCode, String serial, String verdict, int attempt) {
        Map<String, Object> m = new java.util.HashMap<>();
        m.put("schemaVersion", 1);
        m.put("eventId", eventId);
        m.put("stationId", stationCode);
        m.put("unitSerial", serial);
        m.put("procedure", Map.of("name", "rf-functional", "revision", "C"));
        m.put("attempt", attempt);
        m.put("startedAt", "2026-12-21T08:00:00Z");
        m.put("completedAt", "2026-12-21T08:01:30Z");
        m.put("result", verdict);
        m.put("measurements", List.of(Map.of("name", "tx_power", "value", 31.8, "unit", "dBm", "low", 32.0,
                "high", 34.0, "pass", !"FAIL".equals(verdict))));
        m.put("equipment", Map.of("id", "RFTS-7", "firmware", "4.2.1"));
        return m;
    }

    public static long specId(JsonNode execution, String name) {
        for (JsonNode m : execution.get("measurements")) {
            if (m.get("name").asText().equals(name)) return m.get("spec_id").asLong();
        }
        throw new AssertionError("No measurement " + name);
    }

    public static String firstSerial(JsonNode wo) {
        return wo.get("units").get(0).get("serial").asText();
    }
}
