# Concurrency-Safe Reservation Engine

A Spring Boot backend for reserving limited resources (such as seats at an event) where **two users can never successfully claim the same resource**, even when requests race, clients retry, or a transaction fails.

> **Project status: Core reservation lifecycle implemented.** Authentication, event and resource management, hold creation, confirmation, cancellation, scheduled expiry, idempotency, PostgreSQL concurrency tests, and OpenAPI documentation are implemented. Release-readiness work is in progress.

---

## Why this project exists

A naive booking flow does this:

1. Check whether the resource is available.
2. Insert a booking.

Two requests can both pass step 1 before either completes step 2, which produces a **double booking**. This project is about preventing that properly, not hiding it behind a UI.

The engineering focus:

- Transaction design and **pessimistic row locking** in PostgreSQL
- **Database-enforced invariants**, so correctness holds even if application code has a bug
- **Idempotent APIs**, so client retries never create a second reservation
- Safe state transitions between confirm, cancel, and expire when they happen concurrently
- Concurrency tests against a **real PostgreSQL**, not only mocks

This is not a ticket-marketplace project. There are no payments, refunds, or pricing engines.

---

## Tech stack

| Concern | Technology | Why |
| --- | --- | --- |
| Language / framework | Java, Spring Boot | REST API, dependency injection, transaction management |
| Persistence | PostgreSQL, Spring Data JPA / Hibernate | Transactional source of truth, relational constraints |
| Migrations | Flyway | Versioned schema. Hibernate runs with `ddl-auto=validate` and never changes the schema |
| Security | Spring Security, JWT, BCrypt | Authentication, role checks, ownership enforcement |
| API documentation | Springdoc OpenAPI, Swagger UI | Interactive API documentation and machine-readable OpenAPI specification |
| Testing | JUnit 5, Mockito, Spring Boot Test, Testcontainers | Unit tests and real-database integration tests |
| Build / runtime | Maven, Docker Compose | Reproducible build and local environment |

Redis, RabbitMQ, a transactional outbox, Prometheus/Grafana and k6 are **planned for a later Advanced release** and are not part of the Core release. See [Roadmap](#roadmap).

---

## Architecture

A **modular monolith**: one deployable Spring Boot application, one PostgreSQL database, clear package boundaries.

```text
REST API (controllers, validation, OpenAPI)
       |
Spring Boot application
  |-- user         (accounts, roles)
  |-- event        (event lifecycle, cancellation policy)
  |-- resource     (reservable items within an event)
  |-- reservation  (hold, confirm, cancel, expire)
  |-- idempotency  (key scope, payload hash, replay result)
  |-- security / exception / config / common
       |
PostgreSQL  (authoritative state, constraints, transactions, row locks)
```

Package layout:

```text
com.malik.reservation
├── config/  security/  exception/  common/
├── user/         (entity, repo, service, controller, dto)
├── event/        (entity, repo, service, controller, dto)
├── resource/     (entity, repo, service)
├── reservation/  (entity, repo, service, controller, dto)
└── idempotency/  (entity, repo, service)
```

Key rules:

- **PostgreSQL decides** whether a resource can be allocated. Nothing else is the authority.
- Business rules live in services, not controllers.
- Entity relationships start **unidirectional** and use `FetchType.LAZY`. Reverse collections are added only when a real use case needs them.

---

## How double booking is prevented

Two independent layers:

**1. Pessimistic row lock (coordination).** Creating a hold runs in one transaction:

1. Lock the target `resources` row.
2. Re-read its state after acquiring the lock.
3. Reject with `409 Conflict` if it is not available.
4. Create the `HELD` reservation with a server-generated expiry.
5. Update the resource state.
6. Store the idempotency result.
7. Commit. Success is returned only after the commit.

**2. Database constraint (defense in depth).** A partial unique index guarantees that at most one active reservation can exist per resource, even if the locking path were bypassed by a bug:

```sql
CREATE UNIQUE INDEX uq_reservations_one_active_per_resource
    ON reservations (resource_id)
    WHERE status IN ('HELD', 'CONFIRMED');
```

The index does not depend on the current time. Expiry is a **persisted state change** (`HELD` to `EXPIRED`) made in a transaction, never inferred from a timestamp.

---

## Data model

Five tables, UUID primary keys generated in Java, `TIMESTAMPTZ` timestamps in UTC.

| Table | Purpose |
| --- | --- |
| `app_users` | Accounts. Unique normalized email, hashed password, role `USER` or `ADMIN` |
| `events` | Name, location, start/end time, status (`DRAFT`, `PUBLISHED`, `CANCELLED`), cancellation cutoff |
| `resources` | A reservable unit in an event. Unique `(event_id, resource_code)`. Status `AVAILABLE`, `HELD`, `BOOKED` |
| `reservations` | One user's claim on one resource. Status `HELD`, `CONFIRMED`, `EXPIRED`, `CANCELLED` |
| `idempotency_records` | Stored result of a successful hold request, unique on `(user_id, operation, key)` |

Design decisions:

- No redundant `event_id` on reservations. The event is reached through `reservation → resource → event`, so there is a single source of truth.
- Reservation history is preserved. Foreign keys use `ON DELETE RESTRICT`.
- Idempotent replays use typed columns, not a raw response blob, and never reconstruct the result from the reservation's current status.

### Reservation lifecycle

```text
           confirm (before expiry)
  HELD ───────────────────────────────▶ CONFIRMED
   │  │                                      │
   │  └── expiry worker ──▶ EXPIRED          │ cancel (before cutoff)
   │                                         ▼
   └── cancel ───────────────────────▶ CANCELLED
```

When a resource is released, it is released **only if** the reservation being transitioned is still the one occupying it.

---

## Idempotency

Hold creation requires an `Idempotency-Key` header.

- Same user + operation + key + same payload: returns the original result, creates nothing new.
- Same key + different payload: rejected with a conflict.
- Concurrent duplicates are settled by the database unique constraint, not by an application-level "check then insert".
- Records are kept for a configurable retention period (default 24 hours).

---

## Project status

Legend: ✅ implemented · 🚧 in progress · 📋 planned

| Area | Status |
| --- | --- |
| Requirements and architecture | ✅ |
| Database schema and Flyway migration | ✅ |
| JPA entities and repositories | ✅ |
| Global exception handling | ✅ |
| Registration, login and JWT security | ✅ |
| Event and resource management | ✅ |
| Hold creation with pessimistic row locking | ✅ |
| Database constraint preventing double booking | ✅ |
| Idempotent hold creation | ✅ |
| Reservation confirmation | ✅ |
| Reservation cancellation | ✅ |
| Scheduled hold expiry | ✅ |
| Concurrent reservation tests | ✅ |
| OpenAPI documentation and Swagger UI | ✅ |

---

## Getting started

### Prerequisites

- Java 21
- Docker Desktop
- Docker Compose

### Environment setup

1. Copy `.env.example` to `.env`.
2. Replace the placeholder database password and JWT secret with your own values.
3. Keep `.env` private. Do not commit it.

### Start PostgreSQL

```bash
docker compose up -d
```

### Run the application

On Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

The application runs on `http://localhost:8080`.

Flyway applies database migrations automatically when the application starts.

### Run tests

On Windows:

```powershell
.\mvnw.cmd test
```

Docker must be running for the Testcontainers integration tests, which use a real PostgreSQL database.

---

## API overview

| Method and path | Access | Purpose |
| --- | --- | --- |
| `POST /api/v1/auth/register` | Public | Register a new user |
| `POST /api/v1/auth/login` | Public | Log in and receive an authentication token |
| `GET /api/v1/events` | Public | List published events |
| `GET /api/v1/events/{id}` | Public | View event details |
| `GET /api/v1/events/{eventId}/resources` | Authenticated | View resource availability |
| `GET /api/v1/admin/events` | Admin | List and filter events |
| `POST /api/v1/admin/events` | Admin | Create an event |
| `GET /api/v1/admin/events/{id}` | Admin | View an event |
| `PUT /api/v1/admin/events/{id}` | Admin | Update an existing event |
| `POST /api/v1/admin/events/{id}/publish` | Admin | Publish an event |
| `POST /api/v1/admin/events/{eventId}/resources` | Admin | Add resources to an event |
| `POST /api/v1/reservations/holds` | Authenticated | Create a reservation hold |
| `POST /api/v1/reservations/{reservationId}/confirm` | Owner | Confirm an unexpired reservation hold |
| `POST /api/v1/reservations/{reservationId}/cancel` | Owner | Cancel an eligible reservation |

### Swagger / OpenAPI

Interactive API documentation is available after starting the application:

- **Swagger UI:** [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html)
- **OpenAPI JSON:** [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs)

The OpenAPI specification documents request schemas, response schemas, pagination parameters, and JWT bearer authentication.

---

## Testing approach

- **Unit tests:** domain state transitions, business rules, validation and idempotency behavior.
- **Integration tests:** database constraints, repository behavior, transaction handling and API security.
- **Concurrency tests using PostgreSQL and Testcontainers:**
  - Two users concurrently attempt to hold the same resource. Exactly one succeeds.
  - Concurrent requests with the same idempotency key and payload replay the same logical reservation.
  - Concurrent requests with the same idempotency key but different payloads result in one successful request and one conflict.

These tests verify specific concurrent request scenarios. They are not a 100-request load test, and no performance or throughput claims are made.

---

## Author

Malik Nadeem · [GitHub](https://github.com/Malik-AK47) · [LinkedIn](https://www.linkedin.com/in/malik-nadeem47/)