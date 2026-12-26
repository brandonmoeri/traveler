# Step 1 — Design: Traveler MES (original plan, superseded)

> **⚠ This is the original Step 1 plan, kept for history. It does not describe the code that was built.**
> The current rules are in [decisions.md](decisions.md), which wins wherever the two disagree. For how to run the code and the real API, see [backend/README.md](../backend/README.md).
>
> | Topic | This plan said | What was built |
> |---|---|---|
> | Backend | TypeScript, Node, Fastify | Java 21, Spring Boot 3.5 (`backend/`) |
> | Live updates | Server-Sent Events, `GET /events` | WebSocket at `/ws/events`; dashboard totals pushed on a timer |
> | Test station | Node simulator script | Python simulator, [`tools/sim_test_station.py`](../tools/sim_test_station.py); per-station API key; results go through Kafka |
> | Serial format | `SAT-2651-000123` (`{prefix}-{YYWW}-{seq}`, one global sequence) | `SAT-000142` (`{prefix}-{6+ digits}`, one counter per product, no date) |
> | Work-order statuses | `released`/`in_progress`/`complete`/`closed` | `DRAFT → RELEASED → CLOSED`, plus `CANCELLED` |
> | Unit statuses | no `cancelled` | adds `CANCELLED` (queued units on a cancelled or early-closed WO) |
> | Login | badge scan or password | username + password only in v1; badge + PIN is deferred |
> | Data model | the tables in §1 | migrations V1–V4; diagrams in the [README](../README.md#data-model) |
> | Also added | — | lots with quarantine, rework part review and loop limit, auto-retest, hard/warning limits, hash-chained audit log |
>
> The screen sketches (§3) are the working UI intent and were brought up to date on 2026-12-21. They use the built serial format and include screens for the rework part review, the rework limit, and lot quarantine. The React frontend in [`frontend/`](../frontend/README.md) is built from them; so far it has login and the station picker.


## Context
`c:\Users\brand\traveler` is empty. We are building an MES that tracks each serialized satellite unit from kitting to pack-out. v1 covers four workflows: build, test, defect handling, and lot trace. It serves three roles: technician on a tablet, production engineer and admin on a desktop. This step produces the design only, with no app code. Once approved, the design below is saved to `docs/design.md` in the repo, and it becomes the spec for Step 2 (build).

> **Superseded:** the build uses Spring Boot, WebSockets and a Python simulator. See the table at the top.

**Stack assumptions** (they shape the API style; change them if you disagree): TypeScript throughout, a Node API (Fastify), PostgreSQL in Docker, a React SPA with separate technician and engineer/admin layouts, and live updates over Server-Sent Events (SSE). The test station is a Node simulator script that POSTs result events.

---

## 1. Data model (PostgreSQL)

> **Superseded:** the built schema adds lots, test results, rework reviews, trace units, station API keys, lines and the audit hash chain, and uses uppercase statuses. See the diagrams in the [README](../README.md#data-model).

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
- **Serials** *(superseded: now `{prefix}-{6+ digits}`, per-product counter; see decisions.md §8)*: `{prefix}-{YY}{WW}-{6-digit global seq}`, for example `SAT-2651-000123`. They are generated in the transaction that releases the work order.
- **Unit status:** `queued` → (first scan) `in_process` → `complete` after the last step. `on_hold` applies whenever the unit has at least one active hold. `scrapped` is terminal. A unit is always located at `current_step.station`.
- **Holds stack:** releasing one hold does not clear the others. For example, if a trace hold is placed on a unit that also has a defect hold, a use-as-is disposition on the defect leaves the unit on hold. When the last hold is released, the unit returns to `queued` or `in_process`.
- **Scan guard:** the scan is rejected (409, with a plain-language reason) if the unit is at a different station, on hold, complete, or scrapped.
- **Completing a step** requires every required checklist item, every required part (qty met), and every required measurement. Out-of-spec values are allowed but flagged, and the technician is prompted to flag a defect.
- **Test events** are idempotent on `event_id`. A result for a unit that is not at that test step is stored and returns 409. Fail → execution `failed`, plus a defect and a hold opened automatically in one transaction.
- **Rework** to step *N* (which must be ≤ the current step): executions at seq ≥ N are marked `superseded`, `current_step` becomes N, and the defect hold is released. Installed parts stay on record. At the redone step, the technician sees the existing installs and can remove or replace them, with a reason. *(Superseded: every part installed at or after step N goes on a review list that must be cleared before the unit can be scanned (sketch T5), and reworks are capped per routing (E2b); see decisions.md §1.)*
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

> **Updated 2026-12-21 to match the build.** Serials and record numbers use the built formats: `SAT-000142`, `D-00087`, `T-00012`, `WO-01042`. New screens cover the later decisions:
> - **T2a:** a part scan rejected because its lot is quarantined.
> - **T5:** the rework part review.
> - **E2b:** a defect ticket at the rework limit.
> - **E6:** lots and the quarantine flow.
> - **E7:** resolving a trace.
>
> Endpoints are named as built (see [backend/README.md](../backend/README.md) and the OpenAPI spec). Error codes are the `code` the server returns, and its `message` is already written for the screen.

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
│   SAT-000140   queued 14 min                              │
│   SAT-000141   queued 9 min                               │
│   SAT-000142   queued 2 min                               │
└───────────────────────────────────────────────────────────┘
```

**T2: Step execution** (left column: what remains; right side: the current task)
```
┌───────────────────────────────────────────────────────────┐
│ SAT-000140   Step 4/9  Harness Install   WO-01042      ✕  │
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

**T2a: Part from a quarantined lot** (shown inside the parts panel; the step stays open and nothing is installed)
```
┌───────────────────────────────────────────────────────────┐
│ SAT-000140   Step 4/9  Harness Install   WO-01042      ✕  │
├──────────────────────┬────────────────────────────────────┤
│ ✔ Checklist   3/3    │ PARTS  – scan each part            │
│ ● Parts       1/2    │  [ scan part barcode _________ ]   │
│ ○ Measurements 0/2   │ ┌────────────────────────────────┐ │
│                      │ │ ✖ LOT QUARANTINED              │ │
│ Instructions ▸       │ │ Lot L5530 of part 100-2240 is  │ │
│                      │ │ quarantined. Do not install    │ │
│                      │ │ it; put the part in the        │ │
│                      │ │ quarantine bin.       [ OK ]   │ │
│                      │ └────────────────────────────────┘ │
│                      │  ✔ 100-2231 Harness A  lot L5521   │
│                      │  ○ 100-2240 Connector  x2  (0/2)   │
├──────────────────────┴────────────────────────────────────┤
│ [ ⚑ FLAG DEFECT ]                    [ COMPLETE STEP ▶ ]  │
└───────────────────────────────────────────────────────────┘
```
The same red panel shows the other part-scan rejections, such as `LOT_UNKNOWN`, `PART_NOT_REQUIRED` and `PART_QTY_EXCEEDED`, with the server's message. OK dismisses the panel and gives the focus back to the scan field.

**T3: Blocked scan** (full-screen colour, one button)
```
┌───────────────────────────────────────────────────────────┐
│                 ⛔  UNIT ON HOLD                          │
│   SAT-000118 — Defect D-00087: Test fail @ TVAC           │
│   Do not work this unit. Place in the hold rack.          │
│                      [   OK   ]                           │
└───────────────────────────────────────────────────────────┘
```
The same layout is used for "Wrong station → go to STN-03", "Already complete", "Scrapped" and "Cancelled". A trace hold shows its trace number and lot, for example "Trace T-00012: 100-2240 lot L5530". A unit waiting for rework review does not use T3; it opens T5.

**T4: Flag defect:** pick a reason from large buttons (Damaged part, Out of spec, Missing part, Other), add a note (required), then CONFIRM. The unit goes on hold and the screen returns to T1.

**T5: Rework part review** (opens when a scan returns `REWORK_REVIEW_PENDING`; rows come from `GET /units/{serial}/rework-review`)
```
┌───────────────────────────────────────────────────────────┐
│ SAT-000118   REWORK – review parts   D-00087           ✕  │
├───────────────────────────────────────────────────────────┤
│ Back at step 4 Harness Install (STN-06). Keep or remove   │
│ each part installed at step 4 or later before work starts.│
│                                                           │
│  Part       Lot     Serial  Qty Step                      │
│  100-2231   L5521   —        1   4   [ KEEP ]  [ REMOVE ] │
│  100-2240   L5530   —        2   4   ✔ Kept    J. Ruiz    │
│  210-0410   L7702   A-0031   1   6   ✖ Removed: Damaged   │
│  300-1150   L8120   —        1   7   [ KEEP ]  [ REMOVE ] │
│                                                           │
│  2 of 4 reviewed                                          │
└───────────────────────────────────────────────────────────┘
```
- **Saving:** each tap is saved at once with `POST /rework-reviews/{id}` `{decision: KEEP|REMOVE, reason}`, and the saved decision is final (`REWORK_REVIEW_DECIDED`). KEEP therefore asks for a one-tap confirm. REMOVE opens reason buttons (Damaged, Suspect lot, Replaced in rework, Other + note); a reason is required (`REASON_REQUIRED`).
- **Removed parts:** the part comes off the unit physically, and the record keeps who removed it and why. If the part was required at the rework step, that requirement is open again in T2, so a replacement has to be scanned. Kept parts still count toward their step's requirement.
- **After the last decision:** the app sends the scan again on its own. At the right station this opens T2 for the rework step; at any other station it shows T3 "Wrong station". The review itself is not tied to a station, so any tablet that scans the unit shows T5.
- **Who can review:** technicians and engineers. A unit on hold cannot be reviewed; the scan shows T3 first.

### Engineer (desktop)

**E1: Line status**
```
┌ Line ───────────────────────────────────────────────── live ● ┐
│ Kitting → Frame → Harness → Avionics → TVAC → Vib → Pack      │
│   12       8       14⚠       6          3      2     5        │ ← WIP; ⚠ = bottleneck
│ Holds: 4   Open defects: 3   FPY today 94.2%   Out today 41   │
├─────────────────────────────┬─────────────────────────────────┤
│ Cycle time by station (bar) │ Open defect tickets             │
│                             │ D-00087 SAT-000118 TVAC fail 2h │
│                             │ D-00088 SAT-000131 Tech flag 40m│
└─────────────────────────────┴─────────────────────────────────┘
```

**E2: Defect ticket** (`GET /defects/{id}`)
```
┌ D-00087  SAT-000118  Open ────────────────────────────────────┐
│ Source: TVAC test fail @ STN-09   2026-12-21 10:14            │
│ Test payload: temp_cycle_3  leak_rate 4.1e-6 (max 1e-6) ✖     │
│ Unit history ▸   Installed parts ▸       Reworks used: 1 of 3 │
├───────────────────────────────────────────────────────────────┤
│ Disposition:  ( ) Rework → [ Step 4 Harness Install ▾ ]       │
│               ( ) Use as-is      ( ) Scrap                    │
│ Notes (required): [__________________________________]        │
│                                     [ Record disposition ]    │
│ Note: unit also has an active trace hold (T-00012)            │
└───────────────────────────────────────────────────────────────┘
```
- **Rework:** the step list holds only `rework_targets`, which are the step where the defect was found and the steps before it. "Reworks used" counts this unit's earlier reworks against the routing's `max_rework_loops`. When a rework is recorded, every part installed at or after the target step is queued for T5, and the unit's traveler (E4) lists them until they are reviewed.
- **Use as-is:** on a failed test, the result is accepted and the unit moves past that test.
- **Scrap:** asks for confirmation: "Scrap SAT-000118? This is final. It releases every hold on the unit and closes its other open defects."
- **Other holds:** they stay. The unit moves again only when every hold on it is cleared, so the trace hold above still needs E7.

**E2b: Defect ticket at the rework limit** (`rework_allowed: false`)
```
┌ D-00093  SAT-000118  Open ────────────────────────────────────┐
│ Source: Vibration test fail @ STN-10   2026-12-22 09:02       │
│ Unit history ▸   Installed parts ▸       Reworks used: 3 of 3 │
├───────────────────────────────────────────────────────────────┤
│ ┌───────────────────────────────────────────────────────────┐ │
│ │ ⚠ Rework limit reached. SAT-000118 has been reworked 3    │ │
│ │   times and its routing allows 3. Only use-as-is or scrap │ │
│ │   remain.                                                 │ │
│ └───────────────────────────────────────────────────────────┘ │
│ Disposition:  (–) Rework            not available             │
│               ( ) Use as-is      ( ) Scrap                    │
│ Notes (required): [__________________________________]        │
│                                     [ Record disposition ]    │
└───────────────────────────────────────────────────────────────┘
```
- **Rework option:** shown but disabled, so the engineer can see why it is missing. Nothing is preselected.
- **No automatic scrap:** the unit stays on hold until an engineer records use-as-is or scrap.
- **Race with another engineer:** if someone records a rework between page load and submit, the server returns `REWORK_LIMIT_REACHED`. The screen shows that message and reloads the ticket.

**E3: Lot trace** (`GET /trace?pn&lot`)
```
┌ Trace ────────────────────────────────────────────────────────┐
│ Part # [100-2240 ▾]  Lot [L5530   ]  [ Search ]               │
│ Lot L5530: Quarantined 12-21 by m.chen   [ Open T-00012 ▸ ]   │
│ 23 units have had this lot installed                          │
│ ☐ Serial      Status      Location         Installed  Now     │
│ ☑ SAT-000101  On hold     STN-07 Avionics  12-19 08:02  2     │
│ ☑ SAT-000102  Complete    —                12-19 08:20  2     │
│ ☐ SAT-000096  In process  STN-05 Frame     12-19 07:40  0 rmvd│
│ ☐ SAT-000090  Scrapped    —                12-18 15:11  2     │
│   …                                                           │
│ Reason [_____________]   [ Hold 21 selected units ]           │
└───────────────────────────────────────────────────────────────┘
```
"Now" is the quantity still installed. A unit at 0 had every piece removed, so it is not selected by default. Scrapped units cannot be held. The lot line appears when the lot is quarantined, and it links to its trace (E7).

**E4: Unit traveler (genealogy):** a header with serial, WO, status, location and "Reworks used: n of max"; a timeline of step executions (operator, times, attempt, superseded); a parts table (pn, lot, serial, removed?); rework reviews (pending, or kept/removed with reason); measurements; test results; defects, dispositions, and holds. Every row links to its audit entry.

**E5: Release work order:** product dropdown, which displays the released routing version and its steps read-only, a quantity field, and [Release]. The confirmation lists the serial range that was generated, for example `SAT-000140` to `SAT-000149`.

**E6: Lots and quarantine** (`GET /lots?pn`, `POST /lots/{id}/quarantine`, `POST /lots/{id}/release`)
```
┌ Lots ─────────────────────────────────────────────────────────┐
│ Part # [100-2240 ▾]                          [ + Receive lot ]│
│ Lot     Supplier       Received    Status                     │
│ L5521   Acme Harness   2026-12-02  Active                     │
│ L5530   Acme Harness   2026-12-09  Active    [ Quarantine… ]  │
│ L5488   Delta Conn.    2026-11-20  Quarantined 12-15 m.chen   │
│                                              [ Release… ]     │
└───────────────────────────────────────────────────────────────┘
```
Quarantine dialog:
```
┌ Quarantine lot L5530 of 100-2240 ─────────────────────────────┐
│ Reason (required) [ Supplier notice SN-221: cracked pins ]    │
│                                                               │
│ ☑ Hold every unit that still contains this lot                │
│     14 units contain it now: 11 in work, 3 complete           │
│   ☐ Also hold the 3 complete units                            │
│                                                               │
│ Installing from this lot is blocked as soon as you confirm.   │
│                             [ Cancel ]  [ Quarantine lot ]    │
└───────────────────────────────────────────────────────────────┘
```
- **Request:** the first box is `start_trace` (on by default) and the second is `include_complete` (off by default). The counts come from a `GET /trace` preview. They are a guide only: the server picks the units when it commits.
- **Result:** with a trace, "Lot L5530 quarantined. Trace T-00012 holds 11 units. [Open trace ▸]". Without one, "Lot L5530 quarantined. No unit needed a hold."
- **Release…:** asks for a reason and warns: "Units held by T-00012 stay on hold until each is resolved in the trace." A quarantined lot cannot be quarantined again (`LOT_ALREADY_QUARANTINED`).

**E7: Trace resolution** (`GET /trace/actions/{id}`, `POST /trace/actions/{id}/units/{serial}/resolve`; open traces are listed from `GET /trace/actions`)
```
┌ T-00012  100-2240 lot L5530  Open  (8 of 11 pending) ─────────┐
│ Reason: Lot quarantined: Supplier notice SN-221: cracked pins │
│ Started 2026-12-21 14:05 by m.chen                            │
├───────────────────────────────────────────────────────────────┤
│ Serial      Unit status  Outcome                              │
│ SAT-000101  On hold      [ Cleared ]  [ Affected ]            │
│ SAT-000102  On hold      [ Cleared ]  [ Affected ]            │
│ SAT-000096  In process   Cleared: pins inspected OK (k.lee)   │
│ SAT-000088  On hold      Affected → D-00091 ▸                 │
│ …                                                             │
└───────────────────────────────────────────────────────────────┘
```
- **Notes:** both buttons ask for notes (required).
- **Cleared:** releases this unit's trace hold.
- **Affected:** opens a `TRACE` defect (D-00091 above), which continues in E2. Its hold goes on before the trace hold comes off, so the unit never leaves hold in between.
- **Holds stack:** a unit with other holds stays on hold, as SAT-000088 does.
- **Closing:** the trace closes when no unit is pending. Releasing the lot's quarantine changes nothing here.

### Admin (desktop)
**A1: Routing editor:** a list of products and their routing versions (Draft/Released badge). The draft editor has an ordered step list (drag to reorder; each step has a station dropdown and a test-step toggle), a "Max rework loops" field (default 3, range 0–20), and a detail pane for the selected step with three tabs: Checklist, Parts, Measurements. Buttons: [Save draft] [Release]. Released routings are read-only and offer [New version].
**A2–A4:** simple table + form CRUD screens for Stations, Part numbers, and Users (role and badge ID).

---

## Deliverable & verification
- On approval, write this design to `c:\Users\brand\traveler\docs\design.md`. No code in this step.
- Check: trace each workflow through the screens and endpoints step by step:
  - build: E5 → T1 → T2 → complete
  - test: simulator → `/test-results` → hold + defect
  - defect: E2 → rework/use-as-is/scrap
  - rework: E2 rework → scan → T5 keep/remove each part → T2 at the rework step
  - rework limit: E2b → use-as-is or scrap only
  - trace: E3 → bulk hold → T3 blocks the scan → E7 cleared/affected
  - quarantine: E6 → trace holds units → T2a rejects the lot, T3 blocks the units → E7 → E2 for affected units

  Confirm that every state change writes to `audit_log` and that each endpoint is reached from a screen or the simulator.
