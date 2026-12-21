# Step 1 — Design: Traveler MES (original plan, superseded)

> **⚠ This is the original Step 1 plan, kept for history. It does not describe the code that was built.**
> The current rules are in [decisions.md](decisions.md), which wins wherever the two disagree. For how to run the code and the real API, see [backend/README.md](../backend/README.md).
>
> | Topic | This plan said | What was built |
> |---|---|---|
> | Backend | TypeScript, Node, Fastify | Java 21, Spring Boot 3.5 (`backend/`) |
> | Live updates | Server-Sent Events, `GET /events` | WebSocket at `/ws/events`; dashboard totals pushed on a timer |
> | Test station | Node simulator script | Python simulator, [`tools/sim_test_station.py`](../tools/sim_test_station.py); per-station API key; results go through Kafka |
> | Serial format | `SAT-2651-000123` (`{prefix}-{YYWW}-{seq}`, one global sequence) | `SAT-000142` (`{prefix}-{6+ digits}`, one sequence per product, no date) |
> | Work-order statuses | `released`/`in_progress`/`complete`/`closed` | `DRAFT → RELEASED → CLOSED`, plus `CANCELLED` |
> | Unit statuses | no `cancelled` | adds `CANCELLED` (queued units on a cancelled or early-closed WO) |
> | Login | badge scan or password | username + password only in v1; badge + PIN is deferred |
> | Also added | — | lots with quarantine, rework part review and loop limit, auto-retest, hard/warning limits, hash-chained audit log |
>
> The screen sketches below are still the working UI intent, but their serials use the old format and no frontend exists yet.


## Context
`c:\Users\brand\traveler` is empty. We are building an MES that tracks each serialized satellite unit from kitting to pack-out. v1 covers four workflows: build, test, defect handling, and lot trace. It serves three roles: technician on a tablet, production engineer and admin on a desktop. This step produces the design only, with no app code. Once approved, the design below is saved to `docs/design.md` in the repo, and it becomes the spec for Step 2 (build).

> **Superseded:** the build uses Spring Boot, WebSockets and a Python simulator. See the table at the top.

**Stack assumptions** (they shape the API style; change them if you disagree): TypeScript throughout, a Node API (Fastify), PostgreSQL in Docker, a React SPA with separate technician and engineer/admin layouts, and live updates over Server-Sent Events (SSE). The test station is a Node simulator script that POSTs result events.

---

## 1. Data model (PostgreSQL)

### Reference data (managed by admin)
| Table | Key columns |
|---|---|
| `users` | id, username, display_name, role (`technician`/`engineer`/`admin`), badge_id (unique, scannable), password_hash, active |
| `stations` | id, code (`STN-04`), name, kind (`kitting`/`assembly`/`test`/`packout`), active |
| `part_numbers` | id, pn (unique), description, tracking (`lot`/`lot_and_serial`), active |
| `products` | id, pn, name, serial_prefix (for example `SAT`) |
| `routings` | id, product_id, version, status (`draft`/`released`/`obsolete`), created_by; unique(product_id, version) |
| `routing_steps` | id, routing_id, seq, station_id, name, instructions, is_test; unique(routing_id, seq) |
| `step_checklist_items` | id, routing_step_id, seq, text, required |
| `step_part_reqs` | id, routing_step_id, part_number_id, qty |
| `step_measurement_specs` | id, routing_step_id, name, unit, min, max, required |

A released routing is never edited. To change it, the admin copies it to a new draft version and releases that.

### Production data
| Table | Key columns |
|---|---|
| `work_orders` | id, wo_number, product_id, routing_id (version fixed at release), quantity, status (`released`/`in_progress`/`complete`/`closed`; *superseded: now `DRAFT`/`RELEASED`/`CLOSED`/`CANCELLED`, see decisions.md §9*), released_by, released_at |
| `units` | id, serial (unique), work_order_id, routing_id, current_step_id (null once complete or scrapped), status (`queued`/`in_process`/`on_hold`/`complete`/`scrapped`), row_version (optimistic lock), created_at, updated_at |
| `step_executions` | id, unit_id, routing_step_id, station_id, operator_id, attempt, status (`open`/`complete`/`failed`/`superseded`), started_at, completed_at |
| `checklist_results` | execution_id, item_id, checked_by, checked_at |
| `part_installs` | id, unit_id, execution_id, part_number_id, lot_number, part_serial (nullable), qty, installed_by, installed_at, removed_by, removed_at, removed_reason |
| `measurements` | id, execution_id, spec_id, value, in_spec, recorded_by, recorded_at |
| `test_results` | id, event_id (unique, for idempotency), unit_id, station_id, routing_step_id, result (`pass`/`fail`), payload jsonb, received_at |
| `defects` | id, defect_number, unit_id, source (`test_fail`/`technician`), test_result_id, routing_step_id, description, status (`open`/`dispositioned`), opened_by, opened_at |
| `dispositions` | id, defect_id (unique), decision (`rework`/`use_as_is`/`scrap`), rework_to_step_id, notes, decided_by, decided_at |
| `holds` | id, unit_id, source (`defect`/`trace`/`manual`), defect_id, trace_action_id, reason, placed_by, placed_at, released_by, released_at |
| `trace_actions` | id, part_number_id, lot_number, reason, unit_count, created_by, created_at |
| `audit_log` | id, at, actor_id, entity_type, entity_id, action, data jsonb. Append-only, written in the same transaction as each change. |

Indexes: `part_installs(part_number_id, lot_number)` for trace, `units(status, current_step_id)` for line status, and `holds(unit_id) WHERE released_at IS NULL`.

### Core rules
- **Serials** *(superseded: now `{prefix}-{6+ digits}`, per-product sequence; see decisions.md §8)*: `{prefix}-{YY}{WW}-{6-digit global seq}`, for example `SAT-2651-000123`. They are generated in the transaction that releases the work order.
- **Unit status:** `queued` → (first scan) `in_process` → `complete` after the last step. `on_hold` applies whenever the unit has at least one active hold. `scrapped` is terminal. A unit is always located at `current_step.station`.
- **Holds stack:** releasing one hold does not clear the others. For example, if a trace hold is placed on a unit that also has a defect hold, a use-as-is disposition on the defect leaves the unit on hold. When the last hold is released, the unit returns to `queued` or `in_process`.
- **Scan guard:** the scan is rejected (409, with a plain-language reason) if the unit is at a different station, on hold, complete, or scrapped.
- **Completing a step** requires every required checklist item, every required part (qty met), and every required measurement. Out-of-spec values are allowed but flagged, and the technician is prompted to flag a defect.
- **Test events** are idempotent on `event_id`. A result for a unit that is not at that test step is stored and returns 409. Fail → execution `failed`, plus a defect and a hold opened automatically in one transaction.
- **Rework** to step *N* (which must be ≤ the current step): executions at seq ≥ N are marked `superseded`, `current_step` becomes N, and the defect hold is released. Installed parts stay on record. At the redone step, the technician sees the existing installs and can remove or replace them, with a reason.
- **Trace** returns every unit with an install of that pn+lot, including installs later removed (shown as "removed"). The bulk hold skips scrapped and complete units by default (the engineer can include complete units), and records one `trace_action` plus one hold per unit.
- **Concurrency:** every unit mutation checks `row_version`, so two tablets cannot complete the same step.

---

## 2. API (`/api/v1`, JSON)
Auth is a session cookie. Badge scan or password login *(superseded: password only in v1, with CSRF tokens; see decisions.md §6)*. Every route checks the caller's role. Errors look like `{code, message}`, where `message` is written for display on a tablet (for example `WRONG_STATION`: "This unit belongs at STN-06 Harness Install").

**Auth:** `POST /auth/login` {badge_id | username+password} · `POST /auth/logout` · `GET /auth/me`

**Technician**
| Method & path | Purpose |
|---|---|
| `GET /stations/:id/queue` | Units waiting at this station |
| `POST /stations/:id/scan` {serial} | Opens or resumes the execution; returns unit, step, checklist, part reqs, measurement specs, prior installs |
| `PUT /executions/:id/checklist/:itemId` {checked} | Tick or untick |
| `POST /executions/:id/parts` {barcode} or {pn, lot, serial?, qty} | Record an install (validated against the part reqs) |
| `POST /part-installs/:id/remove` {reason} | Remove during rework |
| `POST /executions/:id/measurements` {spec_id, value} | Returns `in_spec` |
| `POST /executions/:id/complete` | Validates the step, advances the unit, returns the next station |
| `POST /units/:serial/defects` {description} | Technician flags a defect → hold |

**Test station** (API key, not a user session)
- `POST /test-results` {event_id, serial, station_code, result, measurements[], timestamp} *(superseded: payload is schemaVersion 1, camelCase, with `attempt`; see decisions.md §5)*

**Engineer**
| Method & path | Purpose |
|---|---|
| `POST /work-orders` {product_id, quantity} · `GET /work-orders` · `GET /work-orders/:id` | Release a work order (uses the current released routing) |
| `GET /units?status&station&wo&q` · `GET /units/:serial` | Search; full traveler/genealogy for one unit |
| `GET /defects?status` · `GET /defects/:id` | Ticket queue and detail |
| `POST /defects/:id/disposition` {decision, rework_to_step_id?, notes} | Decide (one disposition per ticket) |
| `GET /trace?pn&lot` | Affected units with status and location |
| `POST /trace/holds` {pn, lot, reason, include_complete?} | Bulk hold |
| `POST /holds/:id/release` {notes} | Release a single hold |
| `GET /dashboard/line` | WIP and holds per station, queue age |
| `GET /dashboard/metrics?from&to` | Throughput, first-pass yield per test step, cycle time per station, open defects |
| `GET /events` (SSE) | Live unit, defect, and hold changes for the dashboards. *Superseded: WebSocket `/ws/events`.* |

**Admin:** CRUD at `/stations`, `/part-numbers`, `/products`, `/users`. Routings: `GET/POST /routings`, `PUT /routings/:id` (drafts only; steps, checklist, part reqs, and specs are nested), `POST /routings/:id/release`, `POST /routings/:id/new-version`. Audit: `GET /audit?entity_type&entity_id`.

---

## 3. Screen sketches

### Technician (tablet, landscape; touch targets ≥ 56 px; the scanner acts as a keyboard wedge, so the scan field always has focus)

**T1: Station idle**
```
┌───────────────────────────────────────────────────────────┐
│ STN-06 Harness Install            J. Ruiz ▾     12:41     │
├───────────────────────────────────────────────────────────┤
│                                                           │
│              ▌ SCAN UNIT SERIAL  ▐                        │
│              [______________________]                     │
│                                                           │
│  Waiting here (3)                                         │
│   SAT-2651-000121   queued 14 min                         │
│   SAT-2651-000122   queued 9 min                          │
│   SAT-2651-000123   queued 2 min                          │
└───────────────────────────────────────────────────────────┘
```

**T2: Step execution** (left column: what remains; right side: the current task)
```
┌───────────────────────────────────────────────────────────┐
│ SAT-2651-000121   Step 4/9  Harness Install   WO-1042  ✕  │
├──────────────────────┬────────────────────────────────────┤
│ ✔ Checklist   3/3    │ PARTS  – scan each part            │
│ ● Parts       1/2    │  [ scan part barcode _________ ]   │
│ ○ Measurements 0/2   │                                    │
│                      │  ✔ 100-2231 Harness A  lot L5521   │
│ Instructions ▸       │  ○ 100-2240 Connector  x2  (0/2)   │
│                      │                                    │
├──────────────────────┴────────────────────────────────────┤
│ [ ⚑ FLAG DEFECT ]                    [ COMPLETE STEP ▶ ]  │
│                                     (disabled until done) │
└───────────────────────────────────────────────────────────┘
```
Measurement entry uses the same right panel: one large numeric keypad per spec, showing "min–max" and a green or red result as soon as the value is entered.

**T3: Blocked scan** (full-screen colour, one button)
```
┌───────────────────────────────────────────────────────────┐
│                 ⛔  UNIT ON HOLD                           │
│   SAT-2651-000118 — Defect D-0087: Test fail @ TVAC      │
│   Do not work this unit. Place in the hold rack.          │
│                      [   OK   ]                           │
└───────────────────────────────────────────────────────────┘
```
(The same layout is used for "Wrong station → go to STN-03", "Already complete", and "Scrapped".)

**T4: Flag defect:** pick a reason from large buttons (Damaged part, Out of spec, Missing part, Other), add an optional note, then CONFIRM. The unit goes on hold and the screen returns to T1.

### Engineer (desktop)

**E1: Line status**
```
┌ Line ───────────────────────────────────────────────── live ● ┐
│ Kitting → Frame → Harness → Avionics → TVAC → Vib → Pack    │
│   12       8       14⚠       6          3      2     5      │ ← WIP; ⚠ = bottleneck
│ Holds: 4   Open defects: 3   FPY today 94.2%   Out today 41  │
├─────────────────────────────┬────────────────────────────────┤
│ Cycle time by station (bar) │ Open defect tickets            │
│                             │ D-0087 SAT-…118 TVAC fail 2h   │
│                             │ D-0088 SAT-…131 Tech flag 40m  │
└─────────────────────────────┴────────────────────────────────┘
```

**E2: Defect ticket**
```
┌ D-0087  SAT-2651-000118  Open ───────────────────────────────┐
│ Source: TVAC test fail @ STN-09   2026-12-21 10:14            │
│ Test payload: temp_cycle_3  leak_rate 4.1e-6 (max 1e-6) ✖     │
│ Unit history ▸   Installed parts ▸                            │
├──────────────────────────────────────────────────────────────┤
│ Disposition:  ( ) Rework → [ Step 4 Harness Install ▾ ]       │
│               ( ) Use as-is      ( ) Scrap                    │
│ Notes: [______________________________________]               │
│                                     [ Record disposition ]    │
│ Note: unit also has an active trace hold (T-0012)            │
└──────────────────────────────────────────────────────────────┘
```

**E3: Lot trace**
```
┌ Trace ───────────────────────────────────────────────────────┐
│ Part # [100-2240 ▾]  Lot [L5530   ]  [ Search ]               │
│ 23 units contain this lot                                      │
│ ☐ Serial           Status      Location        Installed      │
│ ☑ SAT-2651-000101  In process  STN-07 Avionics 12-19 08:02    │
│ ☑ SAT-2651-000102  Complete    —               12-19 08:20    │
│ ☐ SAT-2651-000090  Scrapped    —               12-18 15:11    │
│   …                                                            │
│ Reason [_____________]   [ Hold 21 selected units ]           │
└──────────────────────────────────────────────────────────────┘
```

**E4: Unit traveler (genealogy):** a header with serial, WO, status, and location; a timeline of step executions (operator, times, attempt, superseded); a parts table (pn, lot, serial, removed?); measurements; test results; defects, dispositions, and holds. Every row links to its audit entry.

**E5: Release work order:** product dropdown, which displays the released routing version and its steps read-only, a quantity field, and [Release]. The confirmation lists the serial range that was generated.

### Admin (desktop)
**A1: Routing editor:** a list of products and their routing versions (Draft/Released badge). The draft editor has an ordered step list (drag to reorder; each step has a station dropdown and a test-step toggle), and a detail pane for the selected step with three tabs: Checklist, Parts, Measurements. Buttons: [Save draft] [Release]. Released routings are read-only and offer [New version].
**A2–A4:** simple table + form CRUD screens for Stations, Part numbers, and Users (role and badge ID).

---

## Deliverable & verification
- On approval, write this design to `c:\Users\brand\traveler\docs\design.md`. No code in this step.
- Check: trace each of the four v1 workflows through the screens and endpoints step by step:
  - build: E5 → T1 → T2 → complete
  - test: simulator → `/test-results` → hold + defect
  - defect: E2 → rework/use-as-is/scrap
  - trace: E3 → bulk hold → T3 blocks the scan

  Confirm that every state change writes to `audit_log` and that each endpoint is reached from a screen or the simulator.
