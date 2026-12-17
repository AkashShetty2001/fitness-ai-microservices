# Design Trade-offs

Decisions visible in the code, what they buy, what they cost, and when to revisit them.

## 1. Synchronous HTTP for user validation

**Choice:** `activityService` and `aiService` call `userService` with blocking `RestClient`, 2 s connect and 3 s read timeouts.

| Gain | Cost |
| --- | --- |
| Simple to write, read and debug | A request thread is blocked for up to ~5 s if userService is slow |
| Strong, immediate answer: invalid users are rejected before any write | Temporal coupling: if userService is down, writes and user-reads fail |
| No extra infrastructure | Added latency on every request; no retry, circuit breaker or fallback |

**Revisit when:** userService outages should not block activity tracking. Options: a circuit breaker with a clear 503, caching positive validations briefly, or an event-driven model where user changes are published and each service keeps a local copy of valid user IDs.

## 2. Fail closed when validation can't be done

An unreachable or slow userService produces 503 and **nothing is stored**, instead of storing the activity unverified.

- Gain: no orphan activities for users that don't exist.
- Cost: availability of activityService depends on userService.

The client separates "user doesn't exist" (404) from "couldn't check" (503), so callers can tell a bad request from a transient outage.

## 3. Reference by ID, no cross-service joins

Each service stores `userId` (and aiService stores `activityId`) as plain values in its own database.

- Gain: services deploy and scale independently; each can use the store that suits it (Postgres for users, Mongo for activity data).
- Cost: no referential integrity across services. If a user is soft-deleted later, their existing activities and recommendations remain. Consistency is only enforced at write time.

## 4. Validation depends on the operation

| Endpoint | Validates user? | Why |
| --- | --- | --- |
| `POST /activities` | yes | It creates data that must belong to a real user |
| `GET /recommendations/user/{id}` | yes | Distinguishes "unknown user" (404) from "known user with no recommendations" (200, empty list) |
| `GET /recommendations/activity/{id}` | no | The recommendation is keyed by activity; a lookup miss is already a 404 |

**No activity-validate endpoint.** Adding `GET /activities/{id}/validate` would cost an extra hop and a new failure mode just to return a 404 the lookup already gives. It starts to pay off when aiService *generates* recommendations: it will then need the activity's data, so a `GET /activities/{id}` that returns the activity is more useful than a boolean.

Trade-off: today "activity doesn't exist" and "activity exists but has no recommendation yet" both return 404.

## 5. Kafka between activityService and aiService

**Choice:** after saving an activity, `activityService` publishes it to Kafka (`activity-events`, keyed by `userId`) and returns `201` immediately. `aiService` consumes it, calls Gemini and stores the recommendation.

| Gain | Cost |
| --- | --- |
| Tracking an activity does not wait for a slow LLM call (the Gemini read timeout is 5 minutes) | A recommendation is not available when the `201` is returned; clients must read it later |
| activityService does not call or depend on aiService; either can be down while the other works | Failures are silent to the client: if Gemini fails the activity just never gets a recommendation |
| Key by `userId` keeps one user's events in order | Extra infrastructure (a Kafka broker) to run |
| Another consumer could be added later without changing the producer | The `Activity` class is duplicated in both services; the JSON fields are an implicit contract |

Related choices in the code:

- **Failed Gemini call is logged and dropped, not retried.** The comment in the code says retries would burn API quota. The cost is that a temporary Gemini outage permanently loses those recommendations.
- **Save then publish, with no transaction across MongoDB and Kafka.** A failed publish leaves an activity with no event. A common fix is the outbox pattern.
- **No de-duplication.** If Kafka redelivers a message, a second recommendation is generated and stored.
- **Default recommendation on a parse failure.** The user gets a stored but generic recommendation instead of nothing, at the price of storing low-value data that looks like a real result.
- **Topic is not created in code.** Partition count and retention depend on broker defaults.

**Revisit when:** recommendations must not be lost. Options: retry with backoff and a dead-letter topic, an outbox on the producer side, and an idempotency check on `activityId` before saving.

## 6. Gemini API called directly from aiService

A plain `RestClient` calls Gemini with an API key header, a 5 s connect timeout and a 5 minute read timeout.

- Gain: simple, no SDK dependency, easy to read.
- Cost: the response is parsed by hand from Gemini's JSON, and the prompt relies on the model returning exactly the requested structure. The model name is a config value (`gemini.api.model`), so a wrong value fails at call time rather than at startup. The API key comes from the environment, which keeps it out of the repository but must be provided wherever the service runs.

## 7. Two MongoDB databases, one per service

`aiActivityFitness` and `aiFitnessActivityRecommendation` are separate databases (possibly on one server). This keeps ownership clean at the price of operating more databases. Neither schema is enforced, so shape changes need care.

## 8. Mixed persistence: Postgres plus MongoDB

- Users are relational and uniqueness-sensitive (email), so Postgres with Flyway migrations and a unique constraint fits.
- Activities carry free-form `additionalMetrics` and recommendations are lists of text, so a document store fits.
- Cost: two technologies, two sets of tooling and two auditing mechanisms (JPA auditing and `@EnableMongoAuditing`).

## 9. Soft delete is inconsistent

- `users`: soft delete enforced by `@SQLDelete` and `@SQLRestriction`.
- `recommendations`: has `deletedAt` and queries filter on it, but no code sets it.
- `activities`: no soft delete.

Soft delete keeps history and allows recovery, but a soft-deleted user's email still blocks re-registration because of the unique constraint (returned as 409).

## 10. Read paths without indexes

`activities` has no declared indexes. `recommendations` has none on `userId` or `activityId`. Fine at small scale; the two lookup queries become collection scans as data grows. Add indexes on `userId` and `activityId` before data volume matters.

## 11. Duplicated code across services

Each service has its own copy of `UserServiceClient`, `RestClientConfig`, the response envelope, the exception handler and (for the two Mongo services) the `Activity` class. This avoids a shared library that would couple release cycles, at the cost of fixing the same bug in several places. A shared module becomes worthwhile once there are more callers of userService.

## 12. No gateway and no authentication yet

Clients hit each service directly and every endpoint is open, including `GET /users/{id}` (any caller can read any profile) and the internal `/validate` endpoint. Acceptable for development; the first things to add before exposure are a gateway and token-based auth.

## 13. Eureka without resilience settings

Services find userService by name through Eureka with client-side load balancing. A single Eureka server is a single point of failure for discovery; clients cache the registry, so already-running services keep working for a while if it goes down. Retries are not configured, so one failed call to a single instance surfaces as a 503.

## Suggested next steps

1. Return the stored analysis text and activity type in the recommendation response.
2. Make Kafka processing reliable: retry with backoff, a dead-letter topic, and an idempotency check on `activityId`.
3. Add indexes on `userId` and `activityId`.
4. Add a circuit breaker or retry on the userService calls.
5. Add an API gateway and authentication.
6. Make soft delete consistent, or remove the unused `deletedAt` field.
7. Add Docker Compose for Kafka, MongoDB, PostgreSQL and the services.
