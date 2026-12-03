# Architecture

## Services

| Service | Port | Datastore | Role |
| --- | --- | --- | --- |
| `eureka-server` | 8761 | none | Service registry. Does not register with itself (`register-with-eureka: false`) |
| `userService` | 8081 | PostgreSQL (Flyway-managed) | Registers users, returns profiles, answers "does this user exist?" |
| `activityService` | 8082 | MongoDB `aiActivityFitness` | Stores tracked activities for a user |
| `aiService` | 8083 | MongoDB `aiFitnessActivityRecommendation` | Serves stored recommendations by user or by activity |

Each service owns its own database. No service reads another service's database; the only cross-service access is HTTP.

## Diagram

```mermaid
flowchart LR
    Client([Client])
    Eureka[(Eureka<br/>:8761)]
    User[userService<br/>:8081]
    Activity[activityService<br/>:8082]
    AI[aiService<br/>:8083]
    PG[(PostgreSQL<br/>users)]
    M1[(MongoDB<br/>activities)]
    M2[(MongoDB<br/>recommendations)]

    Client -->|POST /api/v1/activities| Activity
    Client -->|GET /api/v1/recommendations/...| AI
    Client -->|register / profile| User

    Activity -->|GET /users/id/validate| User
    AI -->|GET /users/id/validate| User

    User --- PG
    Activity --- M1
    AI --- M2

    User -.register.-> Eureka
    Activity -.register / lookup.-> Eureka
    AI -.register / lookup.-> Eureka
```

There is no API gateway yet. Clients call each service directly on its own port.

## Service discovery

- Every service registers with Eureka at `${EUREKA_URL:http://localhost:8761/eureka/}` using its IP address (`prefer-ip-address: true`).
- Callers never hard-code a host. `activityService` and `aiService` set `user-service.name: userService` and build their client with base URL `http://userService`.
- The `RestClient.Builder` is annotated `@LoadBalanced`, so Spring Cloud LoadBalancer resolves the name `userService` to an instance registered in Eureka at call time.

## Inter-service communication

| Caller | Callee | Endpoint | Purpose |
| --- | --- | --- | --- |
| `activityService` | `userService` | `GET /api/v1/users/{userId}/validate` | Confirm the user exists before storing an activity |
| `aiService` | `userService` | `GET /api/v1/users/{userId}/validate` | Confirm the user exists before returning their recommendations |

- Calls are **synchronous and blocking**, made with Spring's `RestClient` (not the reactive `WebClient`).
- Timeouts, set in each caller's `RestClientConfig`: **2 s connect, 3 s read**.
- The caller's `UserServiceClient.userExists` turns outcomes into:

| Outcome from `userService` | Result in the caller |
| --- | --- |
| `200` with body `true` | user is valid |
| `200` with body `false`, or `404` | user is not valid, `InvalidUserException` (HTTP 404) |
| `5xx`, connection failure, timeout, unreadable response | `UserServiceUnavailableException` (HTTP 503) |

`aiService` and `activityService` do not call each other.

## Request flows

### Track an activity

```mermaid
sequenceDiagram
    participant C as Client
    participant A as activityService
    participant U as userService
    participant DB as MongoDB
    C->>A: POST /api/v1/activities
    A->>A: validate body
    A->>U: GET /users/{userId}/validate
    U-->>A: true / false
    alt user exists
        A->>DB: save Activity
        A-->>C: 201 Created
    else user missing
        A-->>C: 404
    else userService down or slow
        A-->>C: 503
    end
```

### Get a user's recommendations

```mermaid
sequenceDiagram
    participant C as Client
    participant R as aiService
    participant U as userService
    participant DB as MongoDB
    C->>R: GET /recommendations/user/{userId}
    R->>U: GET /users/{userId}/validate
    U-->>R: true / false
    alt user exists
        R->>DB: find by userId, not deleted, newest first
        R-->>C: 200 list (may be empty)
    else user missing
        R-->>C: 404
    else userService down or slow
        R-->>C: 503
    end
```

`GET /recommendations/activity/{activityId}` does not call `userService`; it is a single MongoDB lookup.

## Cross-cutting conventions

- **Layering** in every service: controller, service, mapper (MapStruct), repository, plus DTOs and a `GlobalExceptionHandler`.
- **Response envelope** `{ success, error, message, data }`. Each service has its own copy (`UserApiResponse`, `TrackActivityApiResponse`, `RecommendationApiResponse`).
- **Validation** with Bean Validation on request DTOs; failures return `400` with `field: message` entries sorted and joined by `; `.
- **Auditing** `createdAt` (and `updatedAt` in userService and activityService) is filled automatically by JPA auditing or `@EnableMongoAuditing`.
- **Stack**: Java 21, Spring Boot (userService 4.1.1 per the README; activityService 4.2.0 per its `pom.xml`), Spring Cloud 2026.0.0 for Eureka, Lombok, MapStruct.

## Not built yet

- API gateway, authentication and authorization (all endpoints are open).
- Any generation of recommendations: `aiService` only reads rows that already exist in its collection. Nothing writes to `recommendations`.
- Any call from `aiService` to `activityService`.
- Retry, circuit breaker or fallback on inter-service calls.
- Docker or compose files; the services are run individually.
