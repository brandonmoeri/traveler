# Traveler MES — core backend

Spring Boot 3.5 / Java 21 backend for the four v1 workflows: build a unit, test a unit (station results through Kafka), handle a defect, and trace a bad part lot. It also covers login, lots, the work-order lifecycle, a hash-chained audit log, the line dashboard and live updates over WebSocket.

The rules and the design target (1 line, ~12 stations, ~1,000 units/day) are in [docs/decisions.md](../docs/decisions.md). Where it disagrees with the original plan in [docs/design.md](../docs/design.md), decisions.md wins.

## Run

```sh
mvn test                                              # H2 (PostgreSQL mode) + in-JVM Kafka
mvn verify                                            # also *IT: real PostgreSQL 16 + Kafka via Testcontainers (needs Docker; skipped without it)
mvn spring-boot:run -Dspring-boot.run.profiles=local  # H2 + demo data, results processed in-process, no Docker
docker compose -f ../docker-compose.yml up -d && mvn spring-boot:run   # PostgreSQL + Kafka
DEMO_SEED=1 docker compose -f ../docker-compose.yml --profile app up -d --build   # all in Docker (Dockerfile here)
python ../tools/sim_test_station.py --serial SAT-000001 --result FAIL --attempt 1   # simulated test station
```

Requires JDK 21 (`JAVA_HOME` must point at it).

The `*IT` tests (`src/test/java/.../postgres`) run the app the way it runs in production: Flyway migrates as the owner, and the app connects as `traveler_app`. They check the audit-log and schema grants, the serial counters under concurrent releases, the V4_1 sequence migration, and ingest through a real broker. CI fails if they are skipped.

**Login:** session-based, with username and password (Spring Security, bcrypt).
1. Call `GET /api/v1/auth/csrf` once. It sets the `XSRF-TOKEN` cookie.
2. Send that cookie's value in the `X-XSRF-TOKEN` header on every write, including `POST /auth/login`.

After 5 failed sign-ins in a row, a username is locked for 15 minutes: login returns 429 `TOO_MANY_ATTEMPTS`, even with the right password. An admin password reset (`POST /users/{id}/password`) unlocks it early. `GET /users` shows `locked_until`.

Roles are checked on each endpoint. The `local` profile seeds:
- users `admin`, `eng` and `tech`, all with the password `traveler-demo`;
- lots, including L7777, which is quarantined;
- the TVAC station key `tsk_demo_STN09_local_only`.

**Database users (PostgreSQL):** Flyway migrates as the owner (`DB_OWNER_USER`/`DB_OWNER_PASSWORD`, default `traveler`). Migration V3_1 creates the app's own user (`DB_USER`/`DB_PASSWORD`, default `traveler_app`), which cannot UPDATE, DELETE or TRUNCATE `audit_log`.

Set `PLANT_ZONE` (e.g. `America/Chicago`) so "today" on the dashboard starts at local midnight.

## API (`/api/v1`, snake_case JSON)

The machine-readable spec is at `/v3/api-docs` and Swagger UI at `/swagger-ui.html`, both public (springdoc, `common/OpenApiConfig`). Set `API_DOCS_ENABLED=false` to turn them off. In the spec:
- each operation's allowed roles are in `x-roles` and in its description;
- operationIds are `method + controller` (`quarantineLot`), so they stay the same between builds;
- `OpenApiTest` writes the spec to `target/openapi.json`, and CI uploads that file as the `openapi-spec` artifact.

The WebSocket is not in the spec.

| Area | Endpoints | Role |
|---|---|---|
| Auth | `GET /auth/csrf`, `POST /auth/login` {username, password}, `POST /auth/logout`, `GET /auth/me`, `POST /auth/password` {current_password, new_password} | public / any user |
| Users | `GET/POST /users`, `PUT /users/{id}` {display_name, role, badge_id, active}, `POST /users/{id}/password` | admin |
| Reference | `GET/POST /stations`, `PUT /stations/{id}` (incl. `auto_retests`); same for `/part-numbers`, `/products` (incl. `revision`; `serial_prefix` unique and fixed) | read: all · write: admin |
| Lots | `POST /lots` {pn, lot, supplier?, received_date?}, `GET /lots[?pn]`, `GET /lots/{id}`, `POST /lots/{id}/quarantine` {reason, start_trace?, include_complete?}, `POST /lots/{id}/release` {reason} | read: all · write: engineer (create: engineer, admin) |
| Routings | `GET /routings[?product_id]`, `GET/PUT /routings/{id}` (steps + `max_rework_loops`), `POST /routings`, `POST /routings/{id}/release`, `POST /routings/{id}/new-version` | admin (read: engineer) |
| Work orders | `POST /work-orders` {product_id, quantity} (DRAFT), `POST /work-orders/{id}/release`, `PUT /work-orders/{id}/quantity` {quantity}, `POST /work-orders/{id}/cancel` {reason}, `POST /work-orders/{id}/close` {reason} (close early), `GET /work-orders[/{id}]` | engineer |
| Units | `GET /units?status&station_id&work_order_id&q&limit&cursor` → `{items, next_cursor}`, `GET /units/{serial}` (traveler), `GET /units/{serial}/label.svg`, `GET /stations/{id}/queue`, `GET /units/{serial}/test-results` | engineer / technician |
| Execution | `POST /stations/{id}/scan` {serial}, `GET /executions/{id}`, `PUT /executions/{id}/checklist/{item_id}` {checked}, `POST /executions/{id}/parts` {barcode \| pn, lot, serial?, qty?}, `POST /part-installs/{id}/remove` {reason}, `POST /executions/{id}/measurements` {spec_id, value}, `POST /executions/{id}/complete` | technician |
| Defects | `POST /units/{serial}/defects` {category, description}, `GET /defects[?status]`, `GET /defects/{id}`, `POST /defects/{id}/disposition` {decision, rework_to_step_id?, notes} | flag: technician · rest: engineer |
| Rework review | `GET /units/{serial}/rework-review`, `POST /rework-reviews/{id}` {decision: KEEP\|REMOVE, reason} | technician |
| Lot trace | `GET /trace?pn&lot`, `POST /trace/holds` {pn, lot, reason, serials?, include_complete?}, `GET /trace/actions[/{id}]`, `POST /trace/actions/{id}/units/{serial}/resolve` {outcome: CLEARED\|AFFECTED, notes} | engineer |
| Holds | `POST /units/{serial}/holds` {reason}, `GET /units/{serial}/holds`, `GET /holds`, `POST /holds/{id}/release` {notes} (manual only), `POST /holds/{id}/override` {reason} | engineer · override: admin |
| Station keys | `POST /stations/{id}/api-keys` {revoke_existing?}, `GET /stations/{id}/api-keys`, `POST /api-keys/{id}/revoke` | admin |
| Test ingest | `POST /test-results` with `X-Api-Key` (camelCase schema-v1 payload) | test station |
| Audit | `GET /audit?entity_type&entity_id`, `GET /audit/verify` (hash chain check) | engineer, admin |
| Dashboard | `GET /dashboard/line[?line_id]`: per-station waiting / in work / on hold, oldest age and bottleneck; totals; FPY per test station (today) | engineer, admin |
| Live | WebSocket `/ws/events` (needs a session). It pushes `{type: unit\|defect\|work_order, ...}` after each commit, and `{type: dashboard, data}` every 2 s | signed-in users |

Errors are `{code, message, details[]}`. `message` is written to show on the tablet as-is.

Part label barcode: `PN|LOT` or `PN|LOT|SERIAL`, read by `execution/PipeLabelParser`, which implements `LabelParser`. Unit serials have one counter per product (a `serial_counters` row): `SAT-000142`.

## Rules worth knowing
- **Work orders:**
  - Statuses: DRAFT → RELEASED → CLOSED, or CANCELLED.
  - Cancel is allowed only before any unit has started. Close early cancels queued units and lets started ones finish.
  - A quantity increase adds units. A decrease cancels queued units only.
  - The work order closes automatically when no unit is open and never reopens.
- **Lots:** parts install only from received, ACTIVE lots. Quarantining a lot holds every unit that contains it (trace) in the same transaction.
- **Routings:** released ones are frozen, and work orders keep the version they were released on.
- **Measurements:** `min`/`max` are hard limits. A reading outside them opens a `MEASUREMENT` defect and puts the unit on hold. `warn_min`/`warn_max` only flag the reading; the step can still complete.
- **Test results:** the endpoint checks the key, the station match, and that the unit is at that station. It then publishes to Kafka (key = unit serial) and returns 202, or 200 `DUPLICATE` for a known `eventId`. A result with more than 200 measurements gets 422, and one whose stored JSON would exceed 16,000 characters gets 413 `PAYLOAD_TOO_LARGE`; neither is queued. The consumer applies the result:
  - PASS completes the test step.
  - A FAIL within the station's `auto_retests` (default `traveler.testing.auto-retests: 1`) waits for a retest.
  - The next FAIL fails the step and opens a `TEST_FAIL` defect with a hold.
  - The fail count is the larger of the payload's `attempt` and the fails recorded on this visit.
  - Every result is stored, so first-pass yield can use the first one.
- **Holds by type:**
  - DEFECT holds clear only through their defect's disposition.
  - TRACE holds clear only by resolving the unit in its trace. AFFECTED opens a defect before the trace hold comes off.
  - MANUAL holds clear through any engineer, with notes.
  - An admin can override any hold; the reason is recorded.
- **Dispositions:**
  - Rework sends the unit back to step N, at or before where the defect was found. Later work is superseded, and every active part installed at or after N must be kept or removed (with a reason) before the unit can be scanned.
  - Each routing has a rework limit (`max_rework_loops`, default 3). At the limit only use-as-is or scrap remain; the unit is never auto-scrapped.
  - Use-as-is waives the failed reading, or moves the unit past the failed test step.
  - Scrap releases every hold on the unit and closes its other defects.
- **Concurrency:** every unit change bumps its version. Actions on a step attempt also lock that row, so two tablets can't advance a unit twice (`ConcurrencyTest`).
- **Audit:**
  - Every state change writes `audit_log` in the same transaction. System actions (test stations) have no actor.
  - Rows form a SHA-256 hash chain, appended at commit under a lock on `audit_chain_head`.
  - `GET /audit/verify` reports the first edited, missing or truncated entry.
