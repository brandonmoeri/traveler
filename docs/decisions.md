# Traveler MES: decisions and design target

This file records the answers to the open questions from the core-backend review (1–12) and how each one is implemented. Where `design.md` disagrees, this file wins: `design.md` is the original Step 1 plan, which assumed a Node stack and different serial and work-order rules. The schema these decisions produced is drawn in the [README's data model](../README.md#data-model).

## Design target (v1)

| | |
|---|---|
| Sites / lines | 1 site, 1 line (`lines` table and `line_id` on stations and work orders exist now; multi-site later) |
| Stations | ~12 |
| Throughput | ~1,000 units/day |
| Event rate | normal peak 10 events/s; simulator bursts of 50/s |

What this sizing drives:
- **Unit lists:** cursor (keyset) pagination on unit id. The default page is 100 and the maximum 500.
- **Indexes:** `units(status, current_step_id)`, `units(current_step_id, status, step_entered_at)`, `part_installs(part_number_id, lot_number)`, `units(completed_at)`, `test_results(received_at)`.
- **Live updates:** the WebSocket at `/ws/events` pushes small change events (`unit`, `defect`, `work_order`), sent only after commit and at most one per entity per transaction. Dashboard totals are calculated on the server and pushed on a timer (`traveler.dashboard.push-ms`, 2 s), never once per event.

## 1. Rework
- Parts are never removed automatically. Every part still installed at or after the rework step goes on a review list. The technician keeps or removes each one (with a reason) before the unit can be scanned again (`REWORK_REVIEW_PENDING`).
- Each routing has a rework limit, `max_rework_loops`, default 3. At the limit, only use-as-is or scrap remain. The unit is never scrapped automatically.

## 2. Failed tests
- Each station allows one automatic retest, set by `stations.auto_retests` or the config `traveler.testing.auto-retests`. The next FAIL opens a `TEST_FAIL` defect.
- Every result is stored. First-pass yield (FPY) uses the first result for each unit and test step, so a failed first attempt counts against FPY even if the retest passes.

## 3. Holds
- **DEFECT** holds clear only through that defect's disposition.
- **TRACE** holds clear only through their trace, when the unit is resolved as CLEARED or AFFECTED.
- **MANUAL** holds can be cleared by any engineer, who must give a reason.
- Holds stack: a unit moves again only when every hold on it is cleared.
- An admin override requires a reason and is recorded in the audit history.

## 4. Limits
- A reading outside the hard limits blocks completion and opens a `MEASUREMENT` defect and hold automatically.
- A reading outside the optional warning limits is flagged (`WARN`), but the step can still complete.

## 5. Test station interface
- Each station has its own API key. Only the SHA-256 hash is stored. Keys can be rotated and are tied to one station.
- Stations post results to `POST /api/v1/test-results`, which publishes them to Kafka. Kafka is never exposed outside the server.
- A result is rejected if the key's station doesn't match the `stationId` in the payload, or the unit is not at that station.
- The payload is schemaVersion 1, camelCase. `eventId` makes resubmission safe (the same event is applied once), and `attempt` drives the retest rule.
- A result must fit the stored payload column: at most 200 measurements, and at most 16,000 characters of JSON. A larger one is refused before it is queued (422 or 413 `PAYLOAD_TOO_LARGE`), so a 202 is never followed by a lost result.

## 6. Login
- **v1:** username and password for every role, checked by Spring Security with a server-side session (JSESSIONID). Passwords are stored as bcrypt hashes (`{bcrypt}` prefix, `DelegatingPasswordEncoder`).
- **CSRF:** login and every other write need a token. The SPA calls `GET /auth/csrf`, which sets the `XSRF-TOKEN` cookie, and echoes the token in the `X-XSRF-TOKEN` header. Login is not exempt, to prevent login CSRF. Only `POST /test-results` is exempt, because it is authenticated by an API key.
- **Lockout:** 5 failed sign-ins in a row lock that username for 15 minutes (`traveler.auth.max-failures`, `traveler.auth.lockout`). Meanwhile even the right password gets 429 `TOO_MANY_ATTEMPTS`. A successful sign-in resets the count, and an admin password reset also unlocks. The lock is stored on the user row, so it survives restarts, and each lock is written to the audit log. Unknown usernames are not tracked.
- Engineers can still do technician work. Every record stores the actual signed-in person.
- **Later:** badge + PIN on the technician tablet comes first, then OIDC/Keycloak, then station certifications.

## 7. Barcodes
- Part labels are read through a `LabelParser` interface. v1 ships `PipeLabelParser` (`PN|LOT` or `PN|LOT|SERIAL`). A GS1 parser can be added later as a second implementation.
- The unit label (`GET /units/{serial}/label.svg`) is a DataMatrix of the serial only. Product, revision and a date code (`DC YYWW`, the ISO week of the work-order release) are printed beside it as text. Everything else is looked up from the serial.

## 8. Serial numbers
- Each product has its own counter, the `serial_counters` row `unit_serial_p{productId}`, which is never reset. A release locks that row (FOR UPDATE) and takes one block of numbers for all its units, so two work orders released at the same moment cannot collide: releases of the same product take turns, and releases of different products don't wait for each other. A rolled-back release gives its numbers back, so serials have no gaps.
- *Changed 2026-12-21:* this was one PostgreSQL sequence per product, created at runtime. That needed `CREATE` on the schema for the app's database user; counter rows don't (migrations V4, V4_1).
- Format: `{prefix}-{6+ digits}`, e.g. `SAT-000142`, with no date in the serial. Prefixes are unique, and a prefix cannot change once set (`PREFIX_LOCKED`).

## 9. Work-order lifecycle
- Statuses: `DRAFT → RELEASED → CLOSED`, plus `CANCELLED`. Releasing pins the routing version and creates the units.
- **Cancel:** only before any unit has started (`WORK_ORDER_STARTED`). Otherwise the work order must be closed early.
- **Close early:** queued units are cancelled, and units in progress finish normally.
- **Quantity:** an increase creates new units. A decrease can only cancel queued units (`NOT_ENOUGH_QUEUED_UNITS`).
- The work order becomes `CLOSED` automatically once every unit is complete, scrapped or cancelled. It is never reopened, even if a finished unit is later reworked.

## 10. Lots
- Each lot records part number, lot number, supplier, received date, and status `ACTIVE` or `QUARANTINED`.
- Installing from an unknown lot is rejected with `LOT_UNKNOWN`, and from a quarantined lot with `LOT_QUARANTINED`.
- `POST /lots/{id}/quarantine` also starts a trace and holds every affected unit in the same transaction. This is the default; send `start_trace: false` to skip it. Releasing the quarantine does not clear trace holds, which are resolved unit by unit.

## 11. Compliance
- No e-signatures in v1.
- **Hash chain:**
  - Each `audit_log` row stores `seq`, `prev_hash` and `hash = SHA-256(seq|prev_hash|at|actor_id|entity_type|entity_id|action|data)`.
  - Rows are written at commit, after locking the single-row `audit_chain_head`, so the chain has no gaps and no forks.
  - `GET /audit/verify` walks the chain and reports the first edited, missing or truncated entry.
- **Database user:** the app connects as `traveler_app`, which has INSERT and SELECT on `audit_log` but no UPDATE, DELETE or TRUNCATE (migration `db/vendor/postgresql/V3_1`), and cannot create objects in the schema (V4_1 revokes `CREATE`). Flyway migrates as the schema owner.
- **Later:** re-entering a PIN to approve a disposition.

## 12. Scale
See the design target above.
