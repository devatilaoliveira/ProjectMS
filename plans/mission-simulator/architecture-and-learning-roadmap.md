# Space Mission Simulator: Architecture and Learning Roadmap

> **Status:** Architecture proposal reviewed alongside the [step-by-step implementation plan](./implementation-step-by-step.md); approval is still pending before implementation.  
> **Goal:** Learn microservices through a fictional system that can be built and exercised incrementally.  
> **Stack:** Eclipse Temurin 25 LTS, Spring Boot 4.2.0, Gradle 9.9.4, local Supabase/PostgreSQL, Kafka 4.4.0 in M5, JUnit Jupiter, and NullAway. Installation and version details are in the [step-by-step implementation plan](./implementation-step-by-step.md).

## 1. Goal and Scope

The system simulates space mission preparation. Orbital physics is outside the project scope: weather, fuel, vehicles, and launch are deterministic scenarios that let us trigger success, rejection, delay, and failure.

The learning goal is to observe the costs and benefits of services that can be run, tested, and deployed independently. The architecture starts with two real services integrated over HTTP. Additional services are introduced in stages when they enable a new learning objective.

The repository has no application implementation yet. The initial stack has been selected to guide the execution plan. A remote database and the final deployment topology are outside the MVP; the first stage uses the local Supabase stack.

## 2. Approach Evaluation

| Approach | What it teaches first | Cost and risk | Decision |
|---|---|---|---|
| Modular monolith followed by extraction | Domain boundaries with little infrastructure | Delays practice with networking, partial failures, and real integration | Valid alternative, but not selected for the first stage |
| Create every service and infrastructure component up front | Complete topology from day one | Too much boilerplate and too many failure sources before a useful flow exists | Not selected |
| **Vertical slice with Mission Control and Logistics; add services later** | Boundaries, data ownership, and real interaction from the MVP | Requires defining the two service contracts before implementation | **Selected** |

This third approach is the middle ground we discussed: plan the architecture and contracts before writing code, build a minimal implementation of two services and integrate them early, then expand the system at each milestone.

## 3. Initial Architecture Decisions

1. **Mission Control coordinates the mission workflow.** It owns mission state and preparation attempts. It does not own inventory, vehicle readiness, or weather forecasts.
2. **Logistics is the source of truth for inventory and reservations.** Availability checks and reservations happen in a local Logistics transaction.
3. **Each service owns its data and migrations.** No service reads or writes another service's tables. Local Supabase provides one PostgreSQL database; in M1, Mission Control and Logistics use separate schemas within it. This is an environment simplification, not complete database isolation. In M6, each service gets dedicated migration and runtime roles with separate permissions. A separate database/project per service is an optional M7 exercise. [Microsoft: data considerations](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/data-considerations)
4. **Synchronous HTTP is the first inter-service transport.** M1 implements a timeout and a manual replay of the same operation after a lost response; M2 adds automatic recovery, retries, and a circuit breaker. Kafka and the outbox come later.
5. **Mission Control does not keep a database transaction open during a network call.** It persists the attempt, commits that local transaction, calls Logistics, and then persists the result in another local transaction.
6. **The attempt identity stays stable across retries.** This lets Logistics recognize a repeated request even if the first reservation was committed and its response was lost.
7. **Kafka arrives in M5; a gateway, Kubernetes, and a service mesh are outside the MVP.** Each later technology is introduced in a milestone with a concrete learning objective.
8. **OpenAPI YAML is the versioned contract; Swagger UI is the local manual client.** Each service exposes Swagger UI loaded with its contract from `contracts/openapi/`, so requests can be exercised without building a frontend. Outside the development environment, the UI and API documentation must be disabled or protected.

These decisions address core distributed-architecture problems: consistency across independent stores, service communication, and failure containment. [Azure Architecture Center: microservices design patterns](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/patterns)

## 4. Architecture Overview

### MVP: Two Services

```mermaid
flowchart LR
    Client[Local Swagger UI or API client] --> MC[Mission Control API]
    MC -->|Synchronous HTTP/JSON| LG[Logistics API]
    MC --> MDB[(Local Supabase PostgreSQL<br/>schema mission_control)]
    LG --> LDB[(Local Supabase PostgreSQL<br/>schema logistics)]
```

Mission Control stores missions and preparation attempts. Logistics stores inventory items and reservations. Each service is an independent process; the local environment starts only the components needed for the current milestone.

### Planned Evolution

```mermaid
flowchart LR
    Client[Client] --> MC[Mission Control: API and orchestration]
    MC --> LG[Logistics: inventory and reservations]
    MC --> VR[Vehicle Readiness: inspection and allocation]
    MC --> WS[Weather Simulator: scenario forecasts]
    MC --> MDB[(Mission Control DB: missions + outbox)]
    LG --> LDB[(Logistics DB)]
    VR --> VDB[(Vehicle DB)]
    WS --> WDB[(Weather DB)]
    MDB -->|pending events| R[Outbox relay]
    R --> B[Broker]
    B --> MH[Mission History: read projection]
    MH --> HDB[(History DB)]
```

Weather Simulator is initially a read-only dependency. Vehicle Readiness gets its own service and database only when it represents a real lifecycle in the exercise, such as inspections, expiration dates, and exclusive allocation by time window. If it is only a readiness boolean, keep it as a local rule or a test simulator.

Mission History is an extension for practicing messaging and projections. It is not the source of truth for mission state.

## 5. Service Boundaries and Data Ownership

| Service | Responsibilities and owned data | Outside its boundary |
|---|---|---|
| **Mission Control** | Mission, approved requirements, preparation attempts, workflow state, and final outcome in the `mission_control` schema | Fuel balance, maintenance state, and weather data source |
| **Logistics** | Inventory items, available quantities, reservation attempts/results, reservations, releases, and rejection reasons in the `logistics` schema | Overall mission state and launch decision |
| **Weather Simulator** *(later milestone)* | Reproducible scenarios, windows, and forecasts | Resource reservations and the final mission decision |
| **Vehicle Readiness** *(later milestone, if justified)* | Inspections, readiness, allocation by time window, and release | Logistics inventory and the full mission workflow |
| **Mission History** *(extension)* | Event-fed read projection | Changing mission state or deciding whether a reservation exists |

Cross-service references use identifiers such as `missionId` and `preparationAttemptId`; they do not give one service access to another service's storage. Microsoft guidance allows services to use the same physical server as long as they do not share schemas or tables. [Microsoft: data considerations](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/data-considerations)

## 6. MVP: Flow and Candidate Contracts

The first use case prepares a mission that requires an integer quantity of fuel. Initial inventory comes from a reproducible development fixture; an administrative replenishment API is outside the MVP. Additional supplies, vehicles, weather, and launch are introduced in later milestones.

### Candidate Contracts

| Service | Operation | Planned semantics |
|---|---|---|
| Mission Control | `POST /missions` | Creates the mission and a preparation attempt. Accepts `Idempotency-Key`; replaying the same key and payload returns the same mission and, if pending, resumes the same attempt. Reusing the key with a different payload returns a conflict. |
| Mission Control | `GET /missions/{missionId}` | Retrieves the known state of the mission and its current attempt. |
| Logistics | `PUT /internal/reservation-attempts/{preparationAttemptId}` | Processes a fuel reservation attempt. Replaying the same identity and payload returns the same result, including a previously recorded rejection; using the same identity with different data returns a conflict. |
| Logistics | `DELETE /internal/reservations/{preparationAttemptId}` | **Later milestone:** releases a reservation idempotently to support compensation. |

These paths and formats are proposals for planning the flow; complete request/response schemas will be recorded in the OpenAPI YAML contracts in milestone 0. Each service's UI loads that contract and allows endpoints to be tested in a browser; the `servers` definition points to the corresponding local port. `PUT` fits the stable resource identity, and HTTP defines idempotent methods; the application must still enforce idempotency in its database and logic. [RFC 9110, section 9.2.2](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2), [springdoc-openapi](https://springdoc.org/getting-started.html)

### MVP Sequence

```mermaid
sequenceDiagram
    actor Client as Client
    participant MC as Mission Control
    participant MDB as Mission Control DB
    participant LG as Logistics
    participant LDB as Logistics DB

    Client->>MC: POST /missions + Idempotency-Key
    MC->>MDB: Persist mission and stable attempt
    MDB-->>MC: Local commit
    MC->>LG: PUT reservation attempt using preparationAttemptId
    LG->>LDB: Check balance and persist reservation in local transaction
    LDB-->>LG: Local commit
    LG-->>MC: Reservation confirmed or business rejection
    MC->>MDB: Persist attempt result
    MC-->>Client: Identifier and current state
```

### States and Failures

| Call result | Expected state | Recovery |
|---|---|---|
| Reservation confirmed | `RESOURCES_RESERVED` | Mission Control records the confirmation |
| Insufficient inventory | `REJECTED` | Terminal business result for that attempt; a new attempt uses a new identifier |
| Timeout or interrupted connection | `PENDING_RECONCILIATION` | Mission Control retains the attempt data and replays the same operation with the same identifier |

The critical case is Logistics committing the reservation while its response is lost. A lookup that finds no reservation does not prove that nothing was reserved: the original request may still be in flight. Recovery replays the same idempotent operation with the same identity; Logistics returns the previously recorded result instead of deducting inventory twice. In M1, the client can check the state and manually replay the same `POST` with the same key; Mission Control resumes the saved attempt. M2 automates this recovery with a worker and bounded retries. An HTTP `202 Accepted` response communicates that the attempt is pending; its detailed status remains available through `GET`. [RFC 9110, section 15.3.3](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.3.3)

Logistics persists the result of every attempt, including an insufficient-balance rejection, identified by `preparationAttemptId`. It checks availability and records the result in one local transaction; if inventory is available, it also records the reservation and updates the available quantity. Two concurrent attempts for the last item cannot both reserve it. Replaying a rejected attempt returns the same rejection; in the MVP, a new `POST /missions` with a new key creates a new mission and attempt. The MVP does not use a shared transaction across services, even though both schemas run on the same local database instance.

### MVP Completion Criteria

- Creating a mission with sufficient inventory produces exactly one reservation and a confirmed state in Mission Control.
- Insufficient inventory produces a clear rejection without changing the balance.
- Replaying a rejected attempt returns the same rejection; a new attempt uses a different identifier.
- Replaying a create request with the same key returns the same mission; changing the body while reusing the key is rejected.
- Two concurrent attempts for the last item produce at most one successful reservation.
- A simulated failure after Logistics commits but before the response reaches the caller converges to one reservation and a final state after replay.
- Restarting Mission Control while an attempt is pending and replaying the same request resumes that attempt without creating another mission or reservation.
- Stopping Logistics produces a bounded timeout and a queryable state; no client remains blocked indefinitely.
- Both services can start and be tested separately. Integration runs both; each writes only to its own Supabase schema.
- Mission creation and lookup can be exercised through each service's local Swagger UI without a custom frontend; workflow calls use Mission Control's UI.
- After a lost response or Mission Control restart, replaying the same `POST` with the same key resumes the attempt and converges to one reservation and a final state.
- Tests cover success, rejection, concurrency, and lost-response cases.

## 7. Concepts to Learn and Qualitative Interview Likelihood

The likelihood estimates below are qualitative, not market statistics. They vary by seniority and role. Interview guides group these topics by level but do not provide representative frequency data; use the table as a study guide. [Example of a recent guide](https://huru.ai/microservices-interview-questions/)

| ID | Concept | Interview likelihood | Project exercise |
|---|---|---|---|
| **C01** | Service boundaries and trade-offs | Very high | Justify Mission Control and Logistics as distinct capabilities; identify when a new service is not justified |
| **C02** | Data ownership / database per service | Very high | Keep schemas separate in the MVP; create dedicated roles in M6; compare separate-database isolation in M7 |
| **C03** | Communication, APIs, and contracts; synchronous HTTP versus asynchronous events | Very high | Define OpenAPI YAML contracts and exercise endpoints with Swagger UI; later compare HTTP calls with events |
| **C04** | Resilience: timeouts, retries, circuit breakers, and bulkheads | High | Simulate slow or unavailable Logistics; start with timeouts and safe retries, then add other mechanisms |
| **C05** | Eventual consistency, Saga, and compensation | High, especially in system design | Reserve fuel and a vehicle; cancel preparation and release both if a later step fails |
| **C06** | Idempotency, duplicates, and delivery guarantees | High for asynchronous systems | Replay a reservation after a lost response without duplicating its effect |
| **C07** | Performance, fan-out, and backpressure | High in backend/system design | Measure concurrency and retries in M2; measure fan-out, saturation, and queues in M7 |
| **C08** | Observability: logs, metrics, and traces | High for production operations roles | Log identifiers starting in M1; add distributed metrics and traces in M6 |
| **C09** | Component, integration, and contract testing | High in backend roles | Test each service in isolation and verify consumer contracts; integrate the real services |
| **C10** | Transactional outbox | Medium-high for messaging roles | Persist a state change and its event in the same local transaction before publishing |
| **C11** | Configuration, health checks, and independent deployment | Medium-high | Start services in containers and exercise independent updates |
| **C12** | API gateway, discovery, and load balancing | Medium; depends on the stack | Try a single entry point in M7, after several services are active |
| **C13** | Inter-service security and authorization | Medium; high in regulated domains | Restrict internal calls, protect credentials, and control who can authorize a mission |
| **C14** | CQRS and event sourcing | Medium-low for general roles | Build a history projection; compare it with conventional state before considering event sourcing |
| **C15** | Kubernetes, service mesh, and advanced distributed-systems topics | Low for getting started; high for platform roles | Run replicas and experiment with network abstractions only after learning the fundamentals |

Architecture references treat database-per-service, Saga, outbox, and component/contract testing as separate patterns. A Saga coordinates local transactions with compensations; it does not provide an automatic global rollback. [microservices.io: pattern catalog](https://microservices.io/patterns/), [Microsoft: Saga pattern](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/patterns#saga)

## 8. Learning and Implementation Milestones

Tests and acceptance criteria evolve alongside the code. Later milestones revisit concepts in greater depth.

| Milestone | Scope | Concepts practiced | Completion criteria |
|---|---|---|---|
| **M0 — Planning and bootstrap** | Review both plans and record technology decisions and candidate contracts. Once approved, install tools, generate the two independent builds, and version the OpenAPI YAML files. | C01, C02, C03, C09, C11 | Architecture and sequence are reviewed; each service build and the local Supabase stack can be started independently |
| **M1 — Mission Control + Logistics MVP** | Two services, synchronous HTTP, local Swagger UI loading the YAML contracts, separate schemas in the same local Supabase database, fuel reservation, mission lookup, a basic timeout, and manual replay of the same operation. Dedicated PostgreSQL roles are deferred to M6. | C01, C02, C03, C04 (basic timeout), C06, C08 (IDs in logs), C09, C11 (local execution) | All MVP criteria above pass; the services start independently and the workflow can be exercised through the local Swagger UI |
| **M2 — Recovery and fault isolation** | Strengthen bounded retries with backoff, automatic recovery after restart, and a recovery worker; add a circuit breaker. M1 already supports recovery by manually replaying the request. Measure concurrency and resource limits. | C04, C06, C07, C08, C09 | Repeated failures do not create duplicates or block the workflow indefinitely; pending states are visible and recoverable |
| **M3 — Weather Simulator** | Add deterministic forecasts by time window. Mission Control queries conditions and records the forecast used for its decision. Test delay, rejection, and unavailability. | C01, C03, C04, C07, C09 | Scenarios are reproducible; forecast results and timeouts appear in mission state; no inventory rules have moved into Weather |
| **M4 — Vehicle Readiness and Saga** | If exclusive inspection and allocation are justified, add Vehicle Readiness. Orchestrate fuel reservation, vehicle allocation, and a final weather check deliberately performed after the reservations to exercise compensation. Release reservations when a later step fails; persist Saga state. | C02, C04, C05, C06, C09 | A failure after a reservation triggers idempotent compensation; a restart resumes the Saga; failed compensation remains pending and recoverable |
| **M5 — Kafka, messaging, and outbox** | Introduce Kafka to publish `MissionPrepared` and feed Mission History. Write the mission transition and outbox event in the same local commit; the relay publishes versioned events; the consumer deduplicates, updates its projection, and commits the offset after the database commit. | C03, C05, C06, C08, C09, C10; introduction to C14 | A crash between commit and publication does not lose the event; repeated delivery does not duplicate the projection; history converges after a delay |
| **M6 — Operations, security, and contracts** | Create PostgreSQL migration/runtime roles per service; add traces/metrics, contract tests, internal authentication, health/readiness checks, and externalized configuration. | C02, C08, C09, C11, C13 | A mission can be traced across services; schema access and internal endpoints are controlled; incompatible changes are detected |
| **M7 — Load, gateway, and scalability** | Generate load, vary instance counts, control queues, and evaluate saturation; optionally experiment with an API gateway and a separate database per service. | C04, C07, C08, C11, C12 | Identify bottlenecks with metrics; calls and queues have limits; justify the gateway and database isolation level |
| **M8 — Advanced extensions** | Compare a CQRS projection with query composition; experiment with event sourcing, Kubernetes, and a service mesh as optional exercises. | C14, C15 | For each pattern, explain the problem it addresses, its operating cost, and why it should be kept or removed |

### Why the Broker Comes After the HTTP Saga

The HTTP flow lets us learn the state machine and compensations before adding message delivery and an outbox. A Saga does not inherently require a broker; coordination can be orchestrated, while asynchronous transport is a separate evolution. Once there are events, the outbox solves the problem of recording a local change and publishing its message without a distributed transaction. [microservices.io: Saga](https://microservices.io/patterns/data/saga.html), [microservices.io: transactional outbox](https://microservices.io/patterns/data/transactional-outbox.html)

In M5, starting with a history projection creates a useful consumer without rewriting the entire Saga. Kafka is the project's learning choice and will be used for versioned events and projection replay; that does not mean Kafka is the right choice for every system or simple command.

## 9. Critical Architecture Review

| Check | Assessment |
|---|---|
| Does the MVP teach integration? | Yes. It uses two real processes with HTTP, owned data, timeouts, and the possibility of a lost response. Test doubles complement tests; they do not replace real integration. |
| Can a reservation be duplicated after a timeout? | This is a central MVP risk. A stable attempt identity, a unique constraint in Logistics, and idempotent behavior prevent duplicate reservations. |
| Does a `GET` that finds no reservation prove the call failed? | No. The original request may still be in flight. Recovery replays the same idempotent operation and waits for a definitive result. |
| Does Weather need to compensate for anything? | No. It is a read. Compensation applies to resources that were actually reserved, such as fuel and a vehicle. |
| Does Vehicle need to be a service from the start? | No. It is created only when it has its own lifecycle and state, such as inspections and exclusive allocation. |
| Could Mission Control become a central service that knows everything? | Yes. Mitigate this by keeping only mission state and coordination there; inventory, maintenance, and forecasts remain with their respective owners. |
| Does the Saga automatically roll everything back? | No. Compensation is a new business operation; it can fail and must be persisted, repeatable, and observable. [microservices.io: Saga](https://microservices.io/patterns/data/saga.html) |
| Does the local infrastructure demonstrate full independence? | No. One local Supabase project provides a database with separate schemas. The MVP demonstrates ownership, separate processes, and separate migrations, but not physical/database or user isolation. Dedicated roles arrive in M6; separate databases can be compared in M7. |
| Does Swagger UI replace a product frontend? | No. It is a development client for exploring contracts and sending HTTP requests. The MVP does not need a frontend. |

## 10. Decisions Still Open for M0

- Final OpenAPI contract format and versioning policy.
- Concrete timeout, retry, and concurrency limits, calibrated through tests.
- Scope of internal authentication/authorization and operational metrics in M6.
- Whether the M7 separate-database isolation exercise is worth the additional local setup.

These decisions do not change the MVP's responsibility boundaries. Resolve them before the corresponding milestone and record the criteria and trade-offs.

## References

- [Microsoft Azure Architecture Center — Design patterns for microservices](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/patterns)
- [Microsoft Azure Architecture Center — Data considerations for microservices](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/data-considerations)
- [microservices.io — Pattern language for microservices](https://microservices.io/patterns/)
- [microservices.io — Saga](https://microservices.io/patterns/data/saga.html)
- [microservices.io — Transactional outbox](https://microservices.io/patterns/data/transactional-outbox.html)
- [IETF — RFC 9110, HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110.html)
- [springdoc-openapi — Swagger UI with Spring Boot](https://springdoc.org/getting-started.html)
- [springdoc-openapi — configure the UI to use an OpenAPI file](https://springdoc.org/properties.html?from_column=20423)
- [OpenTelemetry — Context propagation](https://opentelemetry.io/docs/concepts/context-propagation/)
