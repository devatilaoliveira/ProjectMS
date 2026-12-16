# Idempotency keys

## Start with a lost response

Imagine you ask Mission Control to create a mission. It saves the mission to its database, but the network drops before you receive the response. From your side, the request timed out. From Mission Control's side, the mission already exists. If you send the request again, how will the service know whether you want a second mission or are retrying the first one?

An **idempotency key** is an identifier the caller chooses for one intended operation. The caller generates it before the first request and reuses it on every retry of that operation. The service records the key so it can recognize the retry and preserve the original operation's effect. In this example, **one intended mission creation produces one mission**, even if the request arrives several times. [HTTP idempotency](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2) · [AWS Builders' Library on retry-safe APIs](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/)

## Follow a request through ProjectMS

The caller sends `POST /missions` with an `Idempotency-Key` header and a JSON body. The headers carry information about the request, while the JSON body describes the mission. This example uses a UUID chosen by the caller.

```http
POST /missions HTTP/1.1
Host: localhost:8081
Idempotency-Key: 2d5a5ea6-91d2-48b6-9d62-bfcf4fbc6581
Content-Type: application/json
Content-Length: 45

{"missionName":"Lunar Survey","fuelUnits":10}
```

| Identifier | Who chooses it | What it identifies |
| --- | --- | --- |
| `Idempotency-Key` | The caller, before sending the request | The intent to create one mission. Reuse it if the `POST` times out. |
| `missionId` | Mission Control, when it creates the mission | The saved mission. Use it with `GET /missions/{missionId}`. |
| `preparationAttemptId` | Mission Control, when it creates the preparation attempt | The fuel reservation attempt. Mission Control sends it to Logistics in `PUT /internal/reservation-attempts/{attemptId}`. |

| What the caller sends next | What Mission Control does |
| --- | --- |
| Same key and same mission data | Returns the same mission and resumes its saved attempt if preparation is pending. |
| Same key with `fuelUnits` changed to `20` | Returns `409 Conflict` under the ProjectMS contract because the stored request asked for `10`. |
| A fresh key after a fuel rejection | Creates a new mission and preparation attempt. Reusing the original key would return the existing rejection. |

The same risk appears one step deeper. Logistics may save the reservation and deduct 10 units of fuel before its response is lost. Mission Control records `PENDING_RECONCILIATION` because it needs to find out what happened. When it retries with the same `preparationAttemptId`, Logistics returns the saved result. If the inventory started at 100 units, it ends at 90 after both requests. [ProjectMS MVP flow and states](../architecture-and-learning-roadmap.md#6-mvp-flow-and-candidate-contracts) · [ProjectMS OpenAPI contracts](../implementation-step-by-step.md#38-define-the-openapi-contract-boundaries)

## What makes the retry safe?

1. **Save the key and request data.** The server needs enough information to recognize a replay and detect when the caller changed the request. Store the record in the database so it survives a restart.
2. **Let the database enforce uniqueness.** A database `UNIQUE` constraint lets only one request claim the same key. Two requests can arrive at almost the same time and both look up the key before either saves it. The constraint resolves that race. The request that loses the race reads the saved record and checks the payload.
3. **Save each change with its local record.** A database transaction commits a group of changes together. Mission Control saves the key, mission, and attempt in one transaction. Logistics saves the fuel deduction and reservation result in its own transaction. That way, if either service crashes before its transaction commits, the operation can be retried from that service's database state. [ProjectMS implementation plan](../implementation-step-by-step.md#42-implement-logistics-first) · [AWS Builders' Library on recording keys and effects together](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/)

## Interview questions and sample answers

**What problem does an idempotency key solve?** A timeout leaves the caller unsure whether the server made the change. The same key lets the caller retry that operation while the server prevents duplicate effects.

**Is this specific to microservices?** It applies anywhere a caller can retry an operation that changes data. Microservices make it especially visible because a single user action may involve several network calls, each with its own chance of a lost response.

**Can a `POST` be idempotent?** An API can give a specific `POST` endpoint idempotent behavior by accepting a key and recording the operation. HTTP defines `PUT` and `DELETE` as idempotent by their intended effect. In every case, the server implementation has to uphold the contract. [HTTP method semantics](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2)

**Does the retry have to return the same HTTP status?** The effect is what matters. ProjectMS can return `202 Accepted` while preparation is pending and `201 Created` after completion when the caller retries. Both responses refer to the same mission.

**Why use a key if you can compare the JSON body?** Two intentionally separate missions can have the same name and fuel amount. A caller supplies different keys to say it wants two missions, or the same key to retry one mission.

**What if two requests with the same key arrive together?** Use a database uniqueness constraint and save the key with the local business changes in a transaction. The second request can read the winning request's record and use its current state or report a payload conflict.

**How would you test it?** Send the same key twice with the same body, then try two simultaneous requests. Verify that only one mission and one reservation exist. Change the body with the same key and expect `409`. Finally, simulate losing the Logistics response after it saves the reservation. Retry and check that fuel was deducted once. [ProjectMS replay and failure checks](../implementation-step-by-step.md#44-run-both-services)
