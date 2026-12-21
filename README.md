# Traveler

Traveler is a manufacturing execution system (MES) for a satellite assembly line. It replaces the paper traveler that follows each unit down the line. Each unit gets a serial number and an electronic traveler that records every step, part, measurement, test result and defect.

v1 covers four workflows:

- **Build:** a technician scans a unit at a station, works through the checklist, scans parts by lot, records measurements and completes the step.
- **Test:** test stations post results with their own API key. A failure opens a defect and puts the unit on hold.
- **Defect:** an engineer reviews flagged defects and decides rework, use-as-is or scrap.
- **Lot trace:** when a part lot goes bad, quarantining it finds and holds every unit that contains it.

Three roles use it: technicians (on tablets at the stations), engineers and admins. Every change is written to an audit log protected by a hash chain.

> **Status:** the backend is built and tested. The frontend (technician tablet and engineer desktop) is not built yet.

## Architecture

```mermaid
flowchart LR
    subgraph clients[Clients]
        tablet["Technician tablet<br/>(planned)"]
        desk["Engineer / admin desktop<br/>(planned)"]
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

## Run it

You need JDK 21 and Maven. Docker is only needed for the full stack.

```sh
cd backend

# Demo: in-memory database with seed data, no Docker
mvn spring-boot:run -Dspring-boot.run.profiles=local

# Full stack: PostgreSQL + Kafka
docker compose -f ../docker-compose.yml up -d
mvn spring-boot:run

# Tests (H2 + embedded Kafka)
mvn verify
```

The `local` profile seeds the users `admin`, `eng` and `tech`, all with the password `traveler-demo`. To feed it test results, run the simulated station: `python tools/sim_test_station.py --serial SAT-000001 --result FAIL --attempt 1`.

## API

With the app running:

- **Swagger UI:** <http://localhost:8080/swagger-ui.html>. To try calls, run `GET /api/v1/auth/csrf`, then `POST /api/v1/auth/login`; after that, calls run as that user. Each operation lists the roles allowed to call it.
- **OpenAPI spec:** <http://localhost:8080/v3/api-docs> (OpenAPI 3.1). CI also publishes it as the `openapi-spec` artifact on every run.

Generate a TypeScript client from the spec, for example:

```sh
npx openapi-typescript http://localhost:8080/v3/api-docs -o src/api/schema.d.ts
```

Set `API_DOCS_ENABLED=false` to turn off the spec and Swagger UI on a plant server.

## Docs

- [backend/README.md](backend/README.md): endpoints, login flow, configuration and the business rules
- [docs/decisions.md](docs/decisions.md): design target and the v1 decisions (this file wins over design.md)
- [docs/design.md](docs/design.md): the original plan, now partly superseded (see its banner)

## Repository layout

| Path | What |
|---|---|
| `backend/` | Spring Boot service, Flyway migrations, tests |
| `docs/` | Decisions and the original design |
| `tools/sim_test_station.py` | Simulated test station |
| `docker-compose.yml` | PostgreSQL and Kafka for local development |
| `.github/workflows/ci.yml` | CI: `mvn verify` on every PR and on `main` |
