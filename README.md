# Traveler

Traveler is a manufacturing execution system (MES) for a satellite assembly line. It replaces the paper traveler that follows each unit down the line. Each unit gets a serial number and an electronic traveler that records every step, part, measurement, test result and defect.

v1 covers four workflows:

- **Build:** a technician scans a unit at a station, works through the checklist, scans parts by lot, records measurements and completes the step.
- **Test:** test stations post results with their own API key. A failure opens a defect and puts the unit on hold.
- **Defect:** an engineer reviews flagged defects and decides rework, use-as-is or scrap.
- **Lot trace:** when a part lot goes bad, quarantining it finds and holds every unit that contains it.

Three roles use it: technicians (on tablets at the stations), engineers and admins. Every change is written to an audit log protected by a hash chain.

> **Status:** the backend is built and tested. The frontend (`frontend/`) has its base: login, role-based landing pages, the station picker, and the typed API client. Its screens are next.

## Architecture

```mermaid
flowchart LR
    subgraph clients[Clients]
        tablet["Technician tablet<br/>(React SPA)"]
        desk["Engineer / admin desktop<br/>(React SPA)"]
        station["Test stations"]
    end

    subgraph backend["Backend: Spring Boot 3.5, Java 21"]
        api["REST API /api/v1<br/>session + CSRF"]
        ws["WebSocket /ws/events"]
        ingest["Test-result ingest<br/>X-Api-Key"]
        consumer["Result consumer"]
        core["Build · Defects · Holds<br/>Lot trace · Audit chain"]
    end

    pg[("PostgreSQL<br/>Flyway migrations")]
    kafka[["Kafka<br/>topic: test-results"]]

    tablet & desk -->|HTTPS| api
    tablet & desk -.->|live updates| ws
    station -->|POST /test-results| ingest
    ingest --> kafka --> consumer
    api --> core
    consumer --> core
    core --> pg
    core -.->|after commit| ws
```

- Test stations talk HTTP only. Kafka stays inside the server network, keyed by unit serial so each unit's results apply in order.
- Every state change and its audit entry are written in the same transaction.
- For a demo without Docker, the `local` profile swaps PostgreSQL for in-memory H2 and processes results in-process without Kafka.

## Data model

The schema is defined by the Flyway migrations in [`backend/src/main/resources/db/migration`](backend/src/main/resources/db/migration) (V1–V3). It has two halves: the **definition** of how a product is built, and the **record** of what happened to each unit.

### Definition: products, routings, stations, parts

```mermaid
erDiagram
    lines ||--o{ stations : contains
    stations ||--o{ station_api_keys : "authenticated by"
    products ||--o{ routings : "versioned as"
    routings ||--|{ routing_steps : "ordered by seq"
    stations ||--o{ routing_steps : "performed at"
    routing_steps ||--o{ step_checklist_items : "checklist"
    routing_steps ||--o{ step_part_reqs : "parts to install"
    routing_steps ||--o{ step_measurement_specs : "measurements"
    part_numbers ||--o{ step_part_reqs : "required as"
    part_numbers ||--o{ lots : "received as"

    products {
        bigint id PK
        string pn UK
        string serial_prefix UK "SAT, locked once set"
        string revision
    }
    routings {
        bigint id PK
        bigint product_id FK
        int version "unique per product"
        string status "DRAFT, RELEASED, OBSOLETE"
        int max_rework_loops
    }
    routing_steps {
        bigint id PK
        bigint routing_id FK
        int seq "unique per routing"
        bigint station_id FK
        boolean is_test
    }
    stations {
        bigint id PK
        string code UK
        string kind
        bigint line_id FK
        int auto_retests "null = global default"
    }
    station_api_keys {
        bigint id PK
        bigint station_id FK
        string key_hash UK "SHA-256"
        timestamp revoked_at
    }
    step_measurement_specs {
        bigint id PK
        bigint routing_step_id FK
        double min_value "hard limit"
        double max_value "hard limit"
        double warn_min "warning limit"
        double warn_max "warning limit"
    }
    part_numbers {
        bigint id PK
        string pn UK
        string tracking "LOT or LOT_AND_SERIAL"
    }
    lots {
        bigint id PK
        bigint part_number_id FK
        string lot_number "unique per part number"
        string status "ACTIVE, QUARANTINED"
    }
```

A released routing is never edited. A change is made in a new draft version, and each work order pins the version it was released with.

### Record: units, executions, quality

```mermaid
erDiagram
    products ||--o{ work_orders : "built by"
    routings |o--o{ work_orders : "pinned at release"
    work_orders ||--o{ units : "creates on release"
    routing_steps |o--o{ units : "current step"
    units ||--o{ step_executions : "traveler entries"
    routing_steps ||--o{ step_executions : "attempt of"
    step_executions ||--o{ checklist_results : ""
    step_executions ||--o{ part_installs : ""
    step_executions ||--o{ measurements : ""
    units ||--o{ part_installs : contains
    lots ||..o{ part_installs : "pn + lot_number, no FK"
    units |o--o{ test_results : "reported for"
    step_executions |o--o{ test_results : "applied to"
    units ||--o{ defects : has
    test_results |o--o{ defects : "a FAIL opens"
    measurements |o--o{ defects : "outside hard limits opens"
    defects ||--o| dispositions : "decided by"
    defects ||--o{ rework_reviews : "REWORK requires"
    part_installs ||--o{ rework_reviews : "KEEP or REMOVE"
    defects |o--o{ measurements : "waives"
    units ||--o{ holds : "stack of"
    defects |o--o{ holds : "places"
    trace_actions |o--o{ holds : "places"
    lots |o--o{ trace_actions : "quarantine starts"
    trace_actions ||--|{ trace_action_units : "one row per unit"
    units ||--o{ trace_action_units : ""
    holds |o--o| trace_action_units : ""

    work_orders {
        bigint id PK
        string wo_number UK
        bigint routing_id FK "null until released"
        int quantity
        string status "DRAFT, RELEASED, CLOSED, CANCELLED"
    }
    units {
        bigint id PK
        string serial UK "SAT-000142"
        bigint work_order_id FK
        bigint current_step_id FK "null when finished"
        string status "QUEUED, IN_PROCESS, ON_HOLD, COMPLETE, SCRAPPED, CANCELLED"
        bigint row_version "optimistic lock"
    }
    step_executions {
        bigint id PK
        bigint unit_id FK
        bigint routing_step_id FK
        bigint operator_id FK "null for test stations"
        int attempt
        string status "OPEN, COMPLETE, FAILED, SUPERSEDED"
    }
    part_installs {
        bigint id PK
        bigint unit_id FK
        bigint execution_id FK
        bigint part_number_id FK
        string lot_number
        string part_serial
        timestamp removed_at "null while installed"
    }
    measurements {
        bigint id PK
        bigint execution_id FK
        bigint spec_id FK
        double measured_value
        string result "PASS, WARN, FAIL"
        bigint waived_by_defect_id FK
    }
    test_results {
        bigint id PK
        string event_id UK "idempotency key"
        bigint unit_id FK
        bigint station_id FK
        string result "PASS, FAIL as reported"
        string outcome "PASSED, RETEST_ALLOWED, DEFECT_OPENED, REJECTED"
    }
    defects {
        bigint id PK
        string defect_number UK
        bigint unit_id FK
        string source "TEST_FAIL, MEASUREMENT, TECHNICIAN, TRACE"
        string status "OPEN, DISPOSITIONED, CLOSED"
    }
    dispositions {
        bigint id PK
        bigint defect_id FK,UK
        string decision "REWORK, USE_AS_IS, SCRAP"
        bigint rework_to_step_id FK
    }
    rework_reviews {
        bigint id PK
        bigint defect_id FK
        bigint part_install_id FK
        string decision "null = pending, KEEP, REMOVE"
    }
    holds {
        bigint id PK
        bigint unit_id FK
        string source "DEFECT, TRACE, MANUAL"
        bigint defect_id FK
        bigint trace_action_id FK
        timestamp released_at "null = active"
    }
    trace_actions {
        bigint id PK
        string trace_number UK
        bigint part_number_id FK
        string lot_number
        bigint lot_id FK
    }
    trace_action_units {
        bigint id PK
        bigint trace_action_id FK
        bigint unit_id FK
        bigint hold_id FK
        string outcome "PENDING, CLEARED, AFFECTED"
    }
```

How to read it:

- **A unit's traveler** is its `step_executions`, with the checklist ticks, part installs and measurements recorded against each one. A rework marks executions from the rework step onward `SUPERSEDED` rather than deleting them, so the history stays complete.
- **Holds stack.** A unit is `ON_HOLD` while it has any hold with `released_at` null. Releasing one hold leaves the others in place.
- **Lot trace** is a query on `part_installs(part_number_id, lot_number)`, indexed for it. Installs keep the lot number as text: a lot must exist and be `ACTIVE` when the part is installed, but there is no foreign key from the install to `lots`. Removed installs stay on record, so a trace still finds them.
- **Quality loop:** a test that fails after its automatic retest, or a reading outside the hard limits, opens a `defect` and a `hold` in the same transaction. Only the defect's `disposition` clears that hold: use as is, scrap, or rework to an earlier step (at most `max_rework_loops` times). Before rework starts, every part still installed at or after that step needs a `rework_review` (keep or remove).
- **Every test result is stored**, including rejected ones (`unit_id` may be null), and `event_id` makes resubmission harmless.

Not drawn, to keep the diagrams readable:

- **`users`:** every `*_by` column and `step_executions.operator_id` references `users` (role: technician, engineer or admin).
- **`audit_log`** points at any row through `entity_type` and `entity_id` rather than a foreign key. Each row carries `seq`, `prev_hash` and `hash`. The single-row `audit_chain_head` is locked at commit, so the chain has no gaps or forks.
- **`serial_counters`** issues work-order, defect and trace numbers, and unit serials from one row per product, `unit_serial_p{productId}`. Each row is locked FOR UPDATE while a number is taken.

## Run it

You need JDK 21 and Maven. Docker is only needed for the full stack.

```sh
cd backend

# Demo: in-memory database with seed data, no Docker
mvn spring-boot:run -Dspring-boot.run.profiles=local

# Full stack: PostgreSQL + Kafka in Docker, the app on the host
docker compose -f ../docker-compose.yml up -d
mvn spring-boot:run

# Everything in Docker, the app built from backend/Dockerfile (DEMO_SEED=1 adds the demo data and users)
DEMO_SEED=1 docker compose -f ../docker-compose.yml --profile app up -d --build

# Tests (H2 + embedded Kafka)
mvn verify
```

Health probes: `GET /actuator/health/liveness` and `/actuator/health/readiness` (readiness includes the database). They are public and show no details. No other Actuator endpoint is exposed.

The `local` profile (and `DEMO_SEED=1` in compose) seeds the users `admin`, `eng` and `tech`, all with the password `traveler-demo`. To feed it test results, run the simulated station: `python tools/sim_test_station.py --serial SAT-000001 --result FAIL --attempt 1`.

The frontend needs Node 22. With the backend running on port 8080:

```sh
cd frontend
npm ci
npm run dev   # http://localhost:5173, proxies /api and /ws to :8080
```

See [frontend/README.md](frontend/README.md).

## API

With the app running:

- **Swagger UI:** <http://localhost:8080/swagger-ui.html>. To try calls, run `GET /api/v1/auth/csrf`, then `POST /api/v1/auth/login`; after that, calls run as that user. Each operation lists the roles allowed to call it.
- **OpenAPI spec:** <http://localhost:8080/v3/api-docs> (OpenAPI 3.1). CI also publishes it as the `openapi-spec` artifact on every run.

The frontend's TypeScript types are generated from this spec (`npm run gen:api` in `frontend/`). CI fails if the committed types fall out of step with it.

Set `API_DOCS_ENABLED=false` to turn off the spec and Swagger UI on a plant server.

## Docs

- [backend/README.md](backend/README.md): endpoints, login flow, configuration and the business rules
- [docs/decisions.md](docs/decisions.md): design target and the v1 decisions (this file wins over design.md)
- [docs/design.md](docs/design.md): the original plan, now partly superseded (see its banner)

## Repository layout

| Path | What |
|---|---|
| `backend/` | Spring Boot service, Flyway migrations, tests |
| `backend/Dockerfile` | Container image for the backend (multi-stage, non-root, healthcheck on readiness) |
| `frontend/` | React SPA (Vite, TypeScript), API types generated from the spec |
| `docs/` | Decisions and the original design |
| `tools/sim_test_station.py` | Simulated test station |
| `docker-compose.yml` | PostgreSQL and Kafka for local development; the app too with `--profile app` |
| `.github/workflows/ci.yml` | CI: `mvn verify` on every PR and on `main`; `frontend` checks the API types against the spec, then runs typecheck, lint, tests and the build; `compose-smoke` builds the image and starts the whole stack |
