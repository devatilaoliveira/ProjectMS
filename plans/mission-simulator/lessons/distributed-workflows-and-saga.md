# Distributed workflows and the Saga pattern

> **ProjectMS learning path — M1, M2 and M4**
>
> Follow one lunar survey from a normal fuel reservation to a lost response and, eventually, a cancelled launch. By the end, you should be able to trace the transaction boundaries, explain why a retry is safe, and design a compensating action when a distributed operation cannot finish.

**Prerequisites:** [Idempotency keys](idempotency-key.md) and [Flyway and database migrations](flyway.md).

## 1. Act I — The mission that left the control room waiting

At 09:00, a flight planner creates **Lunar Survey 01**. The mission needs 10 units of fuel. Logistics has 100 units available.

The planner sends the following request to Mission Control.

```http
POST /missions HTTP/1.1
Host: localhost:8081
Idempotency-Key: 2d5a5ea6-91d2-48b6-9d62-bfcf4fbc6581
Content-Type: application/json

{"missionName":"Lunar Survey 01","fuelUnits":10}
```

Mission Control creates a mission and a preparation attempt. Logistics reserves the requested fuel. Everything seems straightforward until the network stops delivering responses.

Did Logistics reserve the fuel? Did it reject the request? Did it receive the request at all?

The control room has an incomplete picture. If the planner creates a second preparation attempt to solve the problem, Logistics might reserve another 10 units for the same intended mission.

This uncertainty arises whenever an operation crosses a network boundary. A service can commit a change successfully while the caller receives a timeout. The application must preserve enough information to determine the outcome later. [6](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/) · [2](https://15799.courses.cs.cmu.edu/fall2013/static/papers/cidr07p15.pdf)

## 2. One mission, two service boundaries

![Architecture diagram showing the API caller, Mission Control controller, service, repository and client, the HTTP reservation API, Logistics reservation service, and two service-owned data schemas.](assets/distributed-workflows/architecture.png)

*Figure 1. The M1 architecture and its service-owned transaction boundaries.*

Mission Control owns the mission lifecycle. Logistics owns inventory and reservation decisions. They communicate using HTTP and identify the same reservation attempt with a stable UUID.

For local development, ProjectMS uses a shared PostgreSQL instance with two schemas. The ownership boundary is defined by the service responsible for each schema and is strengthened later with separate database roles. Mission Control sends a request to Logistics and stores the returned outcome in its own schema. Logistics decides whether stock can be reserved and changes its own tables.

| Component | Responsibility |
| --- | --- |
| `MissionController` | Bind and validate HTTP input, call the application service, and map the outcome to the HTTP response. |
| `MissionService` | Coordinate mission preparation and choose the next action based on the saved mission state. |
| `MissionRepository` | Save and retrieve mission data, enforce idempotency through the database, and persist state transitions. |
| `LogisticsClient` | Construct the HTTP request, use configured timeouts, validate the reply, and report whether the outcome is known. |
| Logistics `ReservationService` | Claim a reservation attempt, check inventory, reserve fuel or record a rejection within one transaction. |
| Logistics `InventoryRepository` | Execute the SQL statements that claim an attempt and update inventory and reservations. |

The overall structure is consistent with the **Service Layer** pattern described by Randy Stafford in Martin Fowler's *Patterns of Enterprise Application Architecture*. An application service exposes an operation and coordinates the work needed to fulfil it. The procedural implementation of `createOrResume()` also resembles a Transaction Script, a pattern described in the same book. The two concepts explain the organization of the code, while the patterns below explain its distributed failure handling. [3](https://martinfowler.com/eaaCatalog/serviceLayer.html)

ProjectMS sources · [Mission Control implementation plan](../implementation-step-by-step.md#43-implement-mission-control) · [MissionRepository.java](../../../services/mission-control/src/main/java/dev/projectms/missioncontrol/persistence/MissionRepository.java) · [LogisticsClient.java](../../../services/mission-control/src/main/java/dev/projectms/missioncontrol/client/LogisticsClient.java) · [ReservationService.java](../../../services/logistics/src/main/java/dev/projectms/logistics/domain/ReservationService.java).

## 3. Discovering the recurring structure in the application service

Here is the essential logic of Mission Control's `createOrResume()` method from the M1 implementation plan, with logging omitted to make the decisions easier to follow.

```java
public Mission createOrResume(String key, String missionName, int fuelUnits) {
    Mission mission = missions.createOrLoad(key, missionName, fuelUnits);

    if (!mission.missionName().equals(missionName)
            || mission.fuelUnits() != fuelUnits) {
        throw new IdempotencyConflictException();
    }

    if (!mission.pending()) {
        return mission;
    }

    var result = logistics.reserve(mission);

    if (result.isPresent()) {
        return missions.recordResult(mission.missionId(), result.get());
    }

    return missions.markPendingReconciliation(mission.missionId());
}
```

Read this method as a business workflow. It moves the operation toward a known outcome while preserving the original identity of the mission.

### Step 1 — Create or recover the operation

`missions.createOrLoad(key, missionName, fuelUnits)` attempts to create a mission using the supplied idempotency key. A database uniqueness constraint determines which request owns that key. The winning request creates the mission and its preparation attempt in one local transaction. A competing request with the same key reads the previously saved mission and attempt.

This matters under concurrency. Two requests could both try to create the mission at the same time. PostgreSQL's unique constraint and `INSERT ... ON CONFLICT DO NOTHING` resolve that race. At Read Committed isolation, the following SQL statement can read the winning transaction's committed data. [7](https://www.postgresql.org/docs/17/transaction-iso.html)

### Step 2 — Verify the caller's intent

The two comparisons check whether the caller is using the key for the same original request.

| Incoming request | Meaning | Outcome |
| --- | --- | --- |
| New key, 10 units | Create a mission | Save a new mission and preparation attempt. |
| Same key, same name, 10 units | Retry the original request | Continue the original operation. |
| Same key, same name, 20 units | Conflicting use of the key | Return `409 Conflict`. |
| Different key, same name, 10 units | Another intended mission creation | Create a separate mission and attempt. |

`mission.fuelUnits() != fuelUnits` compares the original **requested** quantity with the new request. Logistics will determine how many units can actually be reserved according to its business rules. In M1 a reservation succeeds for the entire requested amount or is rejected.

This is the retry-safe API technique discussed by Malcolm Featonby in the Amazon Builders' Library. A stable request identifier carries intent. Matching the original parameters detects inconsistent use of that identifier. [6](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/)

### Step 3 — Return a saved terminal outcome

`mission.pending()` is true in `PENDING` and `PENDING_RECONCILIATION`. A previously completed or rejected mission can be returned immediately.

This makes the workflow resumable. Its next action depends on the durable state in the database, so restarting Mission Control does not erase the decision.

### Step 4 — Ask the remote service to perform its operation

`logistics.reserve(mission)` sends a request to the internal Logistics API.

```http
PUT /internal/reservation-attempts/{attemptId}
Content-Type: application/json

{
  "missionId": "a5619b1e-3058-4ed1-95f5-918c7bf8cabc",
  "fuelSku": "FUEL-UNIT",
  "quantity": 10
}
```

The `attemptId` path value is the stored `preparationAttemptId`. Each replay sends the same ID and fields.

The identifier acts as a second idempotency boundary. Mission Control protects mission creation through the caller's key. Logistics protects the reservation through the preparation attempt ID. Both are necessary because each service has a separate local transaction.

### Step 5 — Record what is known

In this implementation, `result.isPresent()` means the client obtained a usable, recognized terminal response from Logistics and verified that it corresponds to the requested attempt. The client also checks that a successful reservation has a reservation ID and a rejection has a reason.

A valid business rejection is still a known outcome. The `Optional` is present in both cases.

| Logistics outcome | Mission Control state | POST response |
| --- | --- | --- |
| Fuel reserved | `RESOURCES_RESERVED` | `201 Created` with the mission and reservation result |
| Fuel unavailable | `REJECTED` | `201 Created` with the mission and rejection reason |
| Unknown outcome | `PENDING_RECONCILIATION` | `202 Accepted` with the mission lookup URI in `Location`, if the mission remains pending |

The HTTP status describes the outcome of the API operation. The mission's business status describes whether preparation succeeded. Mission Control's API creates and returns a mission even when its fuel reservation is rejected. A GET request can then retrieve that state. HTTP defines 202 for a request accepted for processing whose processing is incomplete. ProjectMS also documents retry protection for its POST and its attempt-specific PUT. [11](https://www.rfc-editor.org/rfc/rfc9110.html) · [Mission Control OpenAPI contract](../../../contracts/openapi/mission-control.yaml) · [Logistics OpenAPI contract](../../../contracts/openapi/logistics.yaml).

### Step 6 — Preserve an uncertain outcome

When the client returns an empty `Optional`, the service calls `markPendingReconciliation()`. A timeout, connection failure, unusable response or other handled HTTP failure can leave the outcome unknown.

The repository only changes a row in `PENDING` to `PENDING_RECONCILIATION`. If another concurrent request has already recorded a terminal outcome, the update affects zero rows and the repository reads the existing state. A late timeout therefore cannot overwrite a confirmed reservation.

> **Critical distinction:** The `Optional` is a compact representation of the outcome in M1. A more mature client should retain error classifications. For example, an unavailable service can justify a bounded retry, while an unexpected Logistics `409` indicates an incompatible attempt and deserves investigation. A recovery worker should distinguish such failures and use appropriate retry limits.

### Is this structure a documented design pattern?

The structure combines several patterns and techniques whose responsibilities are complementary.

| Aspect of the workflow | Established concept | Why it is present |
| --- | --- | --- |
| An application method coordinates components | Service Layer / Transaction Script | Keeps the use case in one application operation. |
| Save identity and protect repeated requests | Idempotent API | Preserves one intended business effect despite retries. |
| Advance according to a persisted status | State machine / persisted workflow | Makes progress and recovery explicit. |
| Commit separately within each service | Local transactions and service-owned data | Keeps each owner's changes atomic. |
| Coordinate calls to participants | Orchestration | Determines the sequence of business actions. |
| Revisit an uncertain outcome | Reconciliation | Allows a later attempt to determine what happened. |
| Undo a completed business step after later failure | Compensating transaction | Enables a distributed workflow to recover from a failed step, as in a Saga. |

The exact sequence of statements in `createOrResume()` is specific to the ProjectMS use case. Its shape follows from the guarantees the operation requires. Removing a step is reasonable when the corresponding guarantee is unnecessary.

## 4. Where the database transactions begin and end

A local ACID transaction keeps a group of database changes atomic and durable within the transaction's scope. A distributed workflow may contain several such transactions that finish at different times.

In ProjectMS, Mission Control's application service delegates transactional writes to repository methods. With Spring's transaction proxy and no encompassing application-service transaction, the first repository call commits before the HTTP call, and the result is recorded in a later transaction.

```mermaid
sequenceDiagram
    participant C as API caller
    participant M as Mission Control
    participant MD as Mission DB
    participant L as Logistics
    participant LD as Logistics DB
    C->>M: POST /missions (key K)
    rect rgb(229, 238, 255)
        M->>MD: Tx 1 - insert or load mission + attempt A
        MD-->>M: COMMIT
    end
    M->>L: PUT reservation attempt A (10 units)
    rect rgb(221, 245, 240)
        L->>LD: Tx 2 - claim A, deduct fuel, save result R
        LD-->>L: COMMIT
    end
    L-->>M: RESERVED, reservation R
    rect rgb(229, 238, 255)
        M->>MD: Tx 3 - record RESOURCES_RESERVED
        MD-->>M: COMMIT
    end
    M-->>C: 201 Created
```

*Each shaded region represents a local database transaction. The HTTP exchanges occur between these transactions.*

Keeping the first transaction open during the remote call would leave it holding database resources while waiting on the network. A later rollback of Mission Control's transaction would also leave the independently committed Logistics reservation intact. In this design, the application records its intent before the call so that a restart has enough information to recover it.

The three durable points of progress create two important failure windows.

- Mission Control can stop after its first commit but before the reservation is sent.
- Logistics can commit the reservation before Mission Control records its result.

Both windows are recoverable by replaying the same saved attempt. Pat Helland describes related challenges in his 2007 paper on application-managed consistency across independently owned entities, including the need to remember processed messages and model uncertain operations explicitly. [2](https://15799.courses.cs.cmu.edu/fall2013/static/papers/cidr07p15.pdf)

## 5. Act II — The reply gets lost

![Three panels showing the initial PENDING mission and 100 fuel units, a lost response with PENDING_RECONCILIATION and 90 remaining units, and a successful replay with RESOURCES_RESERVED and the same 90 units.](assets/distributed-workflows/lost-response-replay.png)

*Figure 2. A lost response after a Logistics commit, followed by a retry with the original preparation attempt.*

At the beginning, Mission Control saves one mission, identified here as **M**, and one preparation attempt, **A**. Logistics still has 100 units.

Logistics receives attempt A, deducts 10 units and creates reservation **R**. The attempt and reservation are committed together with the inventory update. The reply never reaches Mission Control.

Mission Control sets the recorded state to `PENDING_RECONCILIATION`. The real reservation already exists and the available inventory is 90 units. The pending state describes what Mission Control knows at that moment.

At 09:01, the planner sends the original POST again using the same key and payload. Mission Control loads M and A, sees a pending mission, and sends the same reservation request. Logistics finds A in its own database, compares the original request fields, and returns R. Mission Control records `RESOURCES_RESERVED`.

Final inventory is 90 units. Two HTTP requests reached Logistics, and its durable business effect occurred once.

### Why Logistics deducts the stock once

Logistics claims an attempt using a unique `attempt_id`. The initial claim, conditional stock update, and saved outcome all belong to the same transaction. The stock update checks availability and subtracts the quantity atomically.

```sql
update logistics.inventory_items
set available_quantity = available_quantity - ?
where sku = ? and available_quantity >= ?;
```

The placeholders represent the quantity, SKU, and quantity check in the JDBC statement. When the update changes zero rows, Logistics saves a rejection. When it changes one row, Logistics saves a reservation. PostgreSQL coordinates concurrent updates so the availability condition is checked against the relevant updated row.

An identical request with an already committed attempt returns the stored result. In a concurrent race, the competing insert waits for the claiming transaction to finish, and the losing request can read the committed attempt. If the claiming transaction rolls back, its reservation and inventory changes roll back too. [Logistics implementation plan](../implementation-step-by-step.md#42-implement-logistics-first) · [7](https://www.postgresql.org/docs/17/transaction-iso.html).

### Failure analysis

| Event | Persisted Mission Control state | What Logistics may have recorded | Safe recovery |
| --- | --- | --- | --- |
| Mission Control crashes before its first commit | No new mission | Nothing for the new attempt | Retry with the original public key. |
| Mission Control crashes after its first commit, before the HTTP call | `PENDING` | No reservation | Resume using the saved attempt A. |
| Logistics rolls back its transaction | Pending or pending reconciliation | No committed changes for A | Replay A. |
| Logistics commits, then the response is lost | `PENDING_RECONCILIATION` after the timeout, or `PENDING` if Mission Control crashed first | A saved terminal result | Replay A and record the saved result. |
| Mission Control commits its final result, but the public response is lost | Terminal state | Saved outcome | Replay the public key and return the same mission. |
| Two concurrent requests use the same key and payload | One mission and one attempt | At most one reservation | Both may contact Logistics with A. Deduplication prevents repeated reservation effects. |
| A late timeout arrives after a concurrent request confirmed the reservation | `RESOURCES_RESERVED` | Confirmed reservation | Keep the terminal state using the conditional update. |

In M1 the caller can replay the POST. The M2 roadmap adds a resumable worker so pending attempts can be recovered automatically. Automatic recovery requires deliberate retry scheduling, backoff, jitter and a policy for persistent failures. [Implementation plan, M2](../implementation-step-by-step.md#5-m2--failures-timeouts-retries-concurrency-and-integration-tests) · [8](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/).

## 6. The Saga pattern — from one remote reservation to a business workflow

A **Saga** coordinates a business operation through a sequence of local transactions. Where a later business step fails, the workflow may need to execute new, compensating operations against changes that have already committed.

Hector Garcia-Molina and Kenneth Salem introduced Sagas in their 1987 ACM SIGMOD paper as a way to decompose long-running database work into smaller transactions that could coexist with other work. Each compensable step has a corresponding action that repairs the effect of partial execution. Chris Richardson and Sam Newman subsequently discuss the use of this idea to coordinate transactions across services. [1](https://doi.org/10.1145/38713.38742) · [4](https://microservices.io/patterns/data/saga.html) · [5](https://www.oreilly.com/library/view/building-microservices-2nd/9781492034018/ch06.html)

In simplified notation, a successful Saga executes local actions:

```text
T1 → T2 → T3 → Complete
```

If T3 is rejected after T1 and T2 committed, the Saga can execute their compensations:

```text
T1 → T2 → T3 rejected → C2 → C1 → Compensated
```

Here, T represents an action and C represents its compensation. A compensation is a new transaction with its own business rules, commit and potential failures. Practical compensation ordering depends on the dependencies between the resources involved. [1](https://doi.org/10.1145/38713.38742) · [9](https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction)

### Act III — Lunar Survey 01 must be cancelled

In the M4 milestone, the mission will have more requirements. In addition to reserving fuel, Mission Control must allocate a vehicle and obtain a final weather decision.

![Future M4 Saga flow showing mission creation, fuel reservation, vehicle allocation, weather check, confirmation on go, and vehicle release followed by fuel release and rejection on no-go.](assets/distributed-workflows/saga-compensation.png)

*Figure 3. The planned preparation Saga, with a forward path and the compensating actions triggered by an adverse weather decision.*

Consider this sequence for the same lunar survey.

1. Mission Control creates the mission and saves the workflow state.
2. Logistics reserves 10 units of fuel.
3. Vehicle Readiness allocates a rover.
4. Weather reports that the launch window is unfavorable.
5. Mission Control initiates compensation, releases the rover, then releases the fuel.
6. Mission Control records the failed preparation after both release outcomes are confirmed.

The weather check is read-only. Its result tells the orchestrator whether preparation can continue. The fuel and vehicle services own the resource reservations and perform the corresponding release operations.

| Forward action | Compensation if the action had committed |
| --- | --- |
| Create mission | Record the rejected or cancelled preparation, preserving its history. |
| Reserve 10 units of fuel | Idempotently release that specific fuel reservation. |
| Allocate rover | Idempotently release that specific vehicle allocation. |
| Read weather forecast | No resource change to reverse. |
| Confirm mission | In this scenario confirmation is the final successful outcome. |

M4 specifies that Mission Control must persist Saga state, track compensation progress, and recover following a restart. Its planned release endpoint for Logistics is `DELETE /internal/reservations/{preparationAttemptId}`. See the [architecture roadmap](../architecture-and-learning-roadmap.md#6-mvp-flow-and-candidate-contracts) and [M4 implementation plan](../implementation-step-by-step.md#7-m4--vehicle-readiness-and-saga-compensation). The diagram illustrates this future milestone. M1 covers the fuel reservation and reconciliation foundation.

### Why compensation needs business logic

Suppose inventory starts at 100. Lunar Survey reserves 10 units, leaving 90. While Mission Control waits for the weather result, another mission reserves 15 units, reducing stock to 75.

Lunar Survey then cancels. Its fuel compensation must release its own 10-unit reservation, leaving 85 available. Restoring the old absolute balance of 100 would incorrectly erase the other mission's reservation.

| Time | Change | Available units |
| --- | --- | ---: |
| 09:00 | Initial stock | 100 |
| 09:01 | Lunar Survey reserves 10 | 90 |
| 09:02 | A different mission reserves 15 | 75 |
| 09:03 | Lunar Survey releases its 10 | 85 |
| 09:04 | Release request is replayed | 85 |

A properly implemented release atomically marks the particular reservation as released and restores its quantity once. Repeating the release returns the existing outcome. Compensation must account for concurrent work and the semantics of each resource. [9](https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction)

### What if compensation also fails?

Imagine the rover is successfully released, but Logistics is unavailable when Mission Control tries to release fuel.

The workflow still has outstanding work. Mission Control should persist a state such as `COMPENSATION_PENDING` in the future Saga model, together with the confirmed rover release and the fuel reservation identity. It can resume the unfinished release later.

A timeout while **reserving** fuel adds another subtlety. The remote action may still be in progress. For this ProjectMS design, first reconcile the original operation using its stable attempt ID. If it is confirmed as reserved, proceed with the appropriate release. Otherwise, a release request arriving before a delayed reservation could leave a resource reserved after the workflow has been cancelled.

Durable progress, idempotent compensation, and observable failures are essential. Even compensation needs recovery when a process stops or a response is lost. For a permanent failure, the workflow may require operator intervention. [9](https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction)

## 7. Saga orchestration and choreography

Two common ways to coordinate a Saga are orchestration and choreography.

```mermaid
flowchart TD
    subgraph ORCH["Orchestration"]
        MC["Mission Control<br/>Saga coordinator"]
        L["Logistics"]
        V["Vehicle Readiness"]
        W["Weather"]
        MC -->|"Reserve / release"| L
        MC -->|"Allocate / release"| V
        MC -->|"Check forecast"| W
    end
    subgraph CHOR["Choreography"]
        E1["MissionCreated event"]
        E2["Logistics handles event<br/>FuelReserved event"]
        E3["Vehicle handles event<br/>VehicleAllocated event"]
        E4["Weather decision event"]
        E1 --> E2 --> E3 --> E4
    end
    classDef coordinator fill:#E5EEFF,stroke:#1D4ED8,color:#13263E
    classDef participant fill:#DDF5F0,stroke:#087D78,color:#13263E
    classDef event fill:#FFF2D7,stroke:#A05C08,color:#13263E
    class MC coordinator
    class L,V,W participant
    class E1,E2,E3,E4 event
```

*The choreography diagram shows the successful event sequence for illustration. Failure events and compensating actions would also be part of a complete design.*

| Dimension | Orchestration | Choreography |
| --- | --- | --- |
| Flow ownership | A coordinator decides which participant acts next. | Participants react to published events. |
| Business path | Explicit in the coordinator's workflow. | Emerges from event handlers and their relationships. |
| Main benefit | Progress and compensation can be easier to trace. | Services can react autonomously to business events. |
| Main trade-off | The coordinator must remain durable and can become complex. | System-wide progress and cyclic event dependencies can become difficult to reason about. |

ProjectMS selects orchestration for the preparation workflow because Mission Control owns the overall mission decision. The individual services retain their resource allocation rules. HTTP is sufficient for learning the initial coordination design. Later use of messaging introduces separate reliability concerns.

When a service changes its database and needs to publish an event, a crash between those actions can lose the event. A transactional outbox stores the business change and the outgoing event record in one local transaction. A relay then delivers the event, potentially more than once, which requires idempotent consumption. That is a related pattern that becomes relevant when ProjectMS introduces messaging in M5. [4](https://microservices.io/patterns/data/saga.html) · [10](https://microservices.io/patterns/data/transactional-outbox.html)

## 8. The limits of the approach

A Saga gives the application a means of reaching a consistent business outcome across service boundaries through coordinated work and recovery. Intermediate states are visible, and the complete workflow has weaker isolation than one database transaction. Reaching a terminal state requires the participants and the recovery process to make progress.

For example, another mission can observe reduced stock while Lunar Survey is still preparing. The inventory update and reservation rules must therefore enforce stock constraints during the workflow. Mission Control must only declare the mission ready once the relevant outcomes are confirmed.

These are business invariants, meaning conditions the system must preserve even when requests arrive concurrently or services fail.

| ProjectMS invariant | Mechanism |
| --- | --- |
| One mission per public idempotency key | Unique key in the Mission Control schema, stored with the original payload. |
| One preparation attempt per mission in M1 | Unique mission reference in the preparation table. |
| At most one reservation for an attempt | Unique claim and reservation references in Logistics, within a transaction. |
| Inventory never becomes negative | Conditional SQL update and database check constraint. |
| Terminal state cannot be overwritten by a late timeout | Conditional state transitions. |
| A cancelled Saga eventually releases confirmed held resources | Durable compensation progress and idempotent releases in M4, assuming recovery can complete. |

The trade-offs are additional database writes, state management, retry logic, more failure states, and a need for operational visibility. Richardson devotes part of his discussion of Sagas to concurrency anomalies and isolation techniques precisely because local transaction isolation alone cannot protect the entire business process. [4](https://microservices.io/patterns/data/saga.html)

### Should every microservice client call use this structure?

The required guarantees depend on what the operation does.

| Example | Appropriate design |
| --- | --- |
| GET a weather forecast | Bounded HTTP call with a suitable cache or retry policy if required. |
| Create a mission only inside Mission Control | A local transaction, with request idempotency if replay protection is required. |
| Reserve fuel through Logistics | Persist intent, use the same attempt identity on retry, and record or reconcile the remote outcome. |
| Prepare a mission requiring fuel, vehicle, and weather approval | A persisted orchestration workflow with compensation for committed resource allocations. |
| Publish mission history to a broker | Transactional outbox and idempotent event consumption, where the database change and event delivery must be reliable. |

A design is appropriate when each part has a concrete responsibility in preserving correctness. Extra persistence and compensation add cost and complexity to operations whose business requirements do not need them.

## 9. Try the story in ProjectMS

Use the local setup described in [section 4.4](../implementation-step-by-step.md#44-run-both-services). After the M1 endpoint is available, open [Mission Control Swagger UI](http://localhost:8081/swagger-ui.html). Ensure the development inventory is seeded and record the starting balance. For the scenarios involving a new mission, generate a fresh UUID for the header in PowerShell.

```powershell
[guid]::NewGuid().ToString()
```

Send `POST /missions` with the generated `Idempotency-Key` and the Lunar Survey JSON from the first section. Save the key, `missionId`, `preparationAttemptId` and the returned `reservationId`, if present.

| Experiment | Observation to verify |
| --- | --- |
| Create a mission with sufficient stock | The mission becomes `RESOURCES_RESERVED`. The stock decreases by 10. |
| Replay the same key with the same request | The same mission, attempt and reservation identities are returned. The stock stays at its new balance. |
| Replay the key with 20 units | The API returns `409 Conflict`. The stored mission and stock remain as before. |
| Stop Logistics and create a mission with a fresh key | Mission Control records an uncertain outcome and returns `202` with the lookup location. |
| Restart Logistics, then replay that request | The original mission and preparation attempt resume. A successful outcome reserves stock once. |
| Simulate a delayed reply after Logistics commits | Logistics has stored its result while Mission Control is pending. Replaying the same operation recovers that result. |

The stopped-Logistics scenario tests an unavailable service. To reproduce the lost-response scenario in Figure 2, delay the response **after the Logistics transaction commits** using the local-only fault injector described in [section 4.6](../implementation-step-by-step.md#46-call-the-workflow-from-powershell-alternative). This is an essential difference in the experiment setup.

### Inspect the persisted evidence

Run these read-only SQL queries in the IntelliJ database console or Supabase Studio. Replace the example key and example attempt UUID in the queries with the values from your Swagger request and response. These are local developer inspection queries. The application services continue to access their own schemas.

```sql
select sku, available_quantity
from logistics.inventory_items
where sku = 'FUEL-UNIT';

select m.mission_id, m.idempotency_key, m.mission_name, m.fuel_units,
       a.preparation_attempt_id, a.status, a.reservation_id, a.rejection_reason
from mission_control.missions m
join mission_control.preparation_attempts a on a.mission_id = m.mission_id
where m.idempotency_key = '2d5a5ea6-91d2-48b6-9d62-bfcf4fbc6581';

select a.attempt_id, a.mission_id, a.fuel_sku, a.quantity,
       a.rejection_reason, r.reservation_id
from logistics.reservation_attempts a
left join logistics.reservations r on r.attempt_id = a.attempt_id
where a.attempt_id = '532aea9d-9f65-45db-bb84-cf79729caec6'::uuid;
```

Look at the same rows before and after each retry. During reconciliation, the Logistics query may already show a reservation while Mission Control shows a pending attempt. After reconciliation, the reservation ID must agree in both results.

When M4 implements the release operations, extend the experiment with an unfavorable weather result. Verify that every confirmed held resource is released, compensation replays have one intended effect, and a restart can recover the unfinished work.

## 10. Check your understanding

<details>
<summary><strong>1. A request times out after Logistics deducts the fuel. Why is it dangerous to generate a new preparation attempt?</strong></summary>

The original attempt might already own a committed reservation. A new attempt carries a different identity, so Logistics may accept it as another business operation. Replaying the original attempt allows Logistics to return the recorded outcome.

</details>

<details>
<summary><strong>2. When is a retry of the public POST a conflict?</strong></summary>

When the caller reuses the saved idempotency key with a different mission name or fuel quantity. The key identifies one intended operation with its original request data.

</details>

<details>
<summary><strong>3. Logistics returns a valid REJECTED business result. Should Mission Control remain pending?</strong></summary>

The outcome is known. Mission Control records the terminal `REJECTED` status and its reason. Pending reconciliation is used for uncertain outcomes.

</details>

<details>
<summary><strong>4. Why use separate local transactions around the HTTP call?</strong></summary>

The first transaction preserves the mission identity and intent. The remote service commits its own result. The final transaction records that result. The saved intent and the stable attempt identity allow recovery if either process stops between commits.

</details>

<details>
<summary><strong>5. If the weather rejects the launch after the vehicle and fuel are reserved, what should the Saga do?</strong></summary>

Record the rejection decision, release the confirmed vehicle allocation and fuel reservation through their owning services, and persist each compensation's outcome. If a release fails or is uncertain, keep its unfinished work recoverable.

</details>

<details>
<summary><strong>6. Does selecting Saga automatically guarantee global isolation and delivery of exactly one request?</strong></summary>

Each participant guarantees its own transaction's isolation and consistency. The workflow can expose intermediate states, and messages or HTTP calls may arrive multiple times. Correctness requires appropriate resource constraints, persisted transitions, and idempotent operations to keep repeated delivery from changing the intended effect.

</details>

## Glossary

| Term | Meaning in this lesson |
| --- | --- |
| Local transaction | An atomic set of database changes within one service's data boundary. |
| Idempotency | Repeating an operation with the same identity preserves the intended business effect. |
| Orchestration | A coordinator selects and invokes the next operation in a workflow. |
| Reconciliation | Resolve an uncertain earlier outcome using saved identity and available evidence. |
| Saga | A coordinated sequence of locally committed business actions with compensations for partial failure. |
| Compensation | A new business action that repairs the effect of a previously committed action. |
| Eventual consistency | Relevant service states can temporarily differ and converge when the workflow's required steps and recovery actions complete. |
| Invariant | A business condition that must hold despite concurrent requests and failures. |
| Transactional outbox | A durable record of events or messages written in the same local transaction as the business change, then delivered independently. |

## References

The figures are original ProjectMS illustrations. The following publications provide the underlying theory and engineering practices.

### Academic papers

- **[1]** **Garcia-Molina, H., and Salem, K. (1987). _Sagas_.** Proceedings of the 1987 ACM SIGMOD International Conference on Management of Data, pp. 249–259. DOI 10.1145/38713.38742. The original transaction model and compensating actions. [ACM Digital Library](https://doi.org/10.1145/38713.38742) · [Princeton technical report](https://www.cs.princeton.edu/techreports/1987/070.pdf)

- **[2]** **Helland, P. (2007). _Life beyond Distributed Transactions: an Apostate's Opinion_.** Conference on Innovative Data Systems Research (CIDR). Discusses application-owned state, repeated messages, tentative operations, and consistency across distributed entities. [Paper](https://15799.courses.cs.cmu.edu/fall2013/static/papers/cidr07p15.pdf)

### Books and architecture patterns

- **[3]** **Fowler, M. (2002). _Patterns of Enterprise Application Architecture_.** Addison-Wesley. Chapter 9 describes organizing domain logic. The Service Layer entry was contributed by Randy Stafford. [Service Layer](https://martinfowler.com/eaaCatalog/serviceLayer.html) · [Transaction Script](https://martinfowler.com/eaaCatalog/transactionScript.html)

- **[4]** **Richardson, C. (2018). _Microservices Patterns: With Examples in Java_.** Manning. Chapter 4, managing transactions with Sagas, particularly coordination and handling the lack of isolation. Chapter 5 discusses business logic organization. [Chapter 4](https://livebook.manning.com/book/microservices-patterns/chapter-4?origin=product-preview-toc) · [Saga pattern catalog](https://microservices.io/patterns/data/saga.html)

- **[5]** **Newman, S. (2021). _Building Microservices: Designing Fine-Grained Systems_, second edition.** O'Reilly Media. Chapter 6, Workflow, discusses transactions, Sagas and workflow failure modes. [Chapter 6](https://www.oreilly.com/library/view/building-microservices-2nd/9781492034018/ch06.html)

### Engineering references

- **[6]** **Featonby, M. _Making retries safe with idempotent APIs_.** Amazon Builders' Library. Explains stable caller request identifiers, replay behavior and the same identifier with different intent. [Article](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/)

- **[7]** **PostgreSQL Global Development Group. _PostgreSQL 17 Documentation_, §13.2, Transaction Isolation.** Explains Read Committed visibility and concurrent updates and inserts used in the ProjectMS repository. [Documentation](https://www.postgresql.org/docs/17/transaction-iso.html)

- **[8]** **Brooker, M. (2019). _Timeouts, retries, and backoff with jitter_.** Amazon Builders' Library. Explains how timeouts, bounded retries and randomized backoff help tolerate transient failures. [Article](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/)

- **[9]** **Microsoft Azure Architecture Center. _Compensating Transaction pattern_.** Describes application-specific reverse actions, concurrency, retryable compensation and recovery after failed compensation. [Pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction)

- **[10]** **Richardson, C. _Transactional outbox_.** Microservices.io pattern catalog. Explains durable database changes and reliable outgoing messages with a relay. [Pattern](https://microservices.io/patterns/data/transactional-outbox.html)

- **[11]** Fielding, R., Nottingham, M., and Reschke, J., eds. (2022). _HTTP Semantics_. RFC 9110, especially §9.2.2 (Idempotent Methods) and §15.3.3 (202 Accepted). [RFC](https://www.rfc-editor.org/rfc/rfc9110.html)

**Reading order:** Featonby's article explains the two idempotency boundaries used in M1. Richardson's Chapter 4 develops the Saga model and its concurrency trade-offs. Garcia-Molina and Salem's paper provides the academic foundation, and Helland's paper extends the discussion to application-managed distributed consistency.
