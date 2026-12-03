# Design Trade-offs

Decisions visible in the code, what they buy, what they cost, and when to revisit them.

## 1. Synchronous HTTP between services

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

## 5. Two MongoDB databases, one per service

`aiActivityFitness` and `aiFitnessActivityRecommendation` are separate databases (possibly on one server). This keeps ownership clean at the price of operating more databases. Neither schema is enforced, so shape changes need care.

## 6. Mixed persistence: Postgres plus MongoDB

- Users are relational and uniqueness-sensitive (email), so Postgres with Flyway migrations and a unique constraint fits.
- Activities carry free-form `additionalMetrics` and recommendations are lists of text, so a document store fits.
- Cost: two technologies, two sets of tooling and two auditing mechanisms (JPA auditing and `@EnableMongoAuditing`).

## 7. Soft delete is inconsistent

- `users`: soft delete enforced by `@SQLDelete` and `@SQLRestriction`.
- `recommendations`: has `deletedAt` and queries filter on it, but no code sets it.
- `activities`: no soft delete.

Soft delete keeps history and allows recovery, but a soft-deleted user's email still blocks re-registration because of the unique constraint (returned as 409).

## 8. Read paths without indexes

`activities` has no declared indexes. `recommendations` has none on `userId` or `activityId`. Fine at small scale; the two lookup queries become collection scans as data grows. Add indexes on `userId` and `activityId` before data volume matters.

## 9. Duplicated code across services

Each service has its own copy of `UserServiceClient`, `RestClientConfig`, the response envelope and the exception handler. This avoids a shared library that would couple release cycles, at the cost of fixing the same bug in several places. A shared module becomes worthwhile once there are more callers of userService.

## 10. No gateway and no authentication yet

Clients hit each service directly and every endpoint is open, including `GET /users/{id}` (any caller can read any profile) and the internal `/validate` endpoint. Acceptable for development; the first things to add before exposure are a gateway and token-based auth.

## 11. Eureka without resilience settings

Services find userService by name through Eureka with client-side load balancing. A single Eureka server is a single point of failure for discovery; clients cache the registry, so already-running services keep working for a while if it goes down. Retries are not configured, so one failed call to a single instance surfaces as a 503.

## Suggested next steps

1. Build the recommendation generation path (and decide whether it is triggered by an activity event or a request).
2. Add indexes on `userId` and `activityId`.
3. Add a circuit breaker or retry on the userService calls.
4. Add an API gateway and authentication.
5. Make soft delete consistent, or remove the unused `deletedAt` field.
