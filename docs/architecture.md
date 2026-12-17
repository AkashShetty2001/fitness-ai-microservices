# Architecture

## Services

| Service | Port | Datastore | Role |
| --- | --- | --- | --- |
| `eureka-server` | 8761 | none | Service registry. Does not register with itself (`register-with-eureka: false`) |
| `userService` | 8081 | PostgreSQL (Flyway-managed) | Registers users, returns profiles, answers "does this user exist?" |
| `activityService` | 8082 | MongoDB `aiActivityFitness` | Stores tracked activities for a user and publishes each one to Kafka |
| `aiService` | 8083 | MongoDB `aiFitnessActivityRecommendation` | Consumes activity events, asks Gemini for recommendations, stores them, and serves them by user or by activity |

Each service owns its own database. No service reads another service's database. Cross-service access happens in two ways only: synchronous HTTP (user validation) and asynchronous Kafka events (new activities).

Infrastructure the services expect on localhost: Kafka broker `localhost:9092`, MongoDB `localhost:27017`, PostgreSQL (userService) and Eureka `localhost:8761`. `aiService` also calls the external Gemini API.

## Diagram

```mermaid
flowchart LR
    Client([Client])
    Eureka[(Eureka<br/>:8761)]
    User[userService<br/>:8081]
    Activity[activityService<br/>:8082]
    AI[aiService<br/>:8083]
    Kafka{{Kafka<br/>topic activity-events}}
    Gemini([Gemini API])
    PG[(PostgreSQL<br/>users)]
    M1[(MongoDB<br/>activities)]
    M2[(MongoDB<br/>recommendations)]

    Client -->|POST /api/v1/activities| Activity
    Client -->|GET /api/v1/recommendations/...| AI
    Client -->|register / profile| User

    Activity -->|GET /users/id/validate| User
    AI -->|GET /users/id/validate| User

    Activity ==>|publish Activity| Kafka
    Kafka ==>|consume Activity| AI
    AI -->|generateContent| Gemini

    User --- PG
    Activity --- M1
    AI --- M2

    User -.register.-> Eureka
    Activity -.register / lookup.-> Eureka
    AI -.register / lookup.-> Eureka
```

Thick arrows are the Kafka path. There is no API gateway yet; clients call each service directly on its own port.

## Service discovery

- Every service registers with Eureka at `${EUREKA_URL:http://localhost:8761/eureka/}` using its IP address (`prefer-ip-address: true`).
- Callers never hard-code a host. `activityService` and `aiService` set `user-service.name: userService` and build their client with base URL `http://userService`.
- The `RestClient.Builder` is annotated `@LoadBalanced`, so Spring Cloud LoadBalancer resolves the name `userService` to an instance registered in Eureka at call time.
- Kafka and Gemini are not discovered through Eureka: the Kafka address is configuration, and Gemini is an external URL.

## Inter-service communication

### Synchronous: user validation over HTTP

| Caller | Callee | Endpoint | Purpose |
| --- | --- | --- | --- |
| `activityService` | `userService` | `GET /api/v1/users/{userId}/validate` | Confirm the user exists before storing an activity |
| `aiService` | `userService` | `GET /api/v1/users/{userId}/validate` | Confirm the user exists before returning their recommendations |

- Calls are **blocking**, made with Spring's `RestClient` (not the reactive `WebClient`).
- Timeouts, set in each caller's `RestClientConfig`: **2 s connect, 3 s read**.
- `UserServiceClient.userExists` turns outcomes into:

| Outcome from `userService` | Result in the caller |
| --- | --- |
| `200` with body `true` | user is valid |
| `200` with body `false`, or `404` | user is not valid, `InvalidUserException` (HTTP 404) |
| `5xx`, connection failure, timeout, unreadable response | `UserServiceUnavailableException` (HTTP 503) |

### Asynchronous: activity events over Kafka

`activityService` and `aiService` do not call each other. They are connected only through Kafka, described next.

## Event streaming with Kafka

When an activity is saved, `activityService` publishes it to a Kafka topic. `aiService` consumes it and generates a recommendation. The client that tracked the activity does not wait for the recommendation.

| Setting | Value | Where |
| --- | --- | --- |
| Broker | `localhost:9092` | `spring.kafka.bootstrap-servers` in both services |
| Topic | `activity-events` | `kafka.topic.name` in both services |
| Message key | the `userId`, as a string | `ActivityService.trackActivity` |
| Message value | the saved `Activity`, as JSON | `JsonSerializer` in activityService |
| Type headers | not sent (`spring.json.add.type.headers: false`) | activityService |
| Consumer group | `activity-processor-group` | aiService |
| Consumer value type | `JsonDeserializer` ignoring type headers; always reads the value as `com.fitness.aiService.schema.Activity`; trusted packages `*` | aiService |

Because the key is the `userId`, all of one user's activities go to the same partition and are read in order. No code in the repository creates the topic; it relies on the broker creating it or on it already existing.

Each service has its own `Activity` class. They are not shared: aiService's copy only has to match the JSON fields activityService writes (`id`, `userId`, `type`, `duration`, `caloriesBurned`, `startTime`, `metrics`).

### Producer: `ActivityService.trackActivity`

1. Validate the user (HTTP call to userService).
2. Save the `Activity` to MongoDB.
3. `kafkaTemplate.send(topic, userId, savedActivity)`.
4. Return `201` to the client.

`send` is asynchronous. The code catches an exception thrown by `send` itself and rethrows it as a `RuntimeException`; a failure that happens later, when the broker's acknowledgement arrives, is not observed. activityService's exception handler has no handler for that `RuntimeException`. The activity is saved before the send, so a failed send leaves an activity in MongoDB with no event and no recommendation.

### Consumer: `ActivityMessageListener.processActivity`

1. `@KafkaListener` receives an `Activity`.
2. `ActivityAiService.generateRecommendations` builds a prompt and calls Gemini.
3. The response is parsed into a `Recommendation`.
4. `recommendationRepository.save` stores it in MongoDB.

A `RestClientException` from the Gemini call is logged and **not rethrown**. The reason in the code: Kafka would redeliver the message and repeat the Gemini call, using up API quota. The consequence is that when the Gemini call fails, that activity gets no recommendation and the message is not retried.

## Gemini integration

`aiService` calls the Gemini REST API with a plain `RestClient`, not the `@LoadBalanced` one, because Gemini is an external host and not registered in Eureka.

| Item | Value |
| --- | --- |
| Base URL | `gemini.api.url` = `https://generativelanguage.googleapis.com/v1beta` |
| Request | `POST /models/{model}:generateContent` |
| Model | `gemini.api.model` in `application.yaml`, currently `gemini-4-hydrogen` (confirm this is a model id your API key can use) |
| Authentication | header `x-goog-api-key`, value `${GEMINI_API_KEY}` |
| Body | `{"contents":[{"parts":[{"text": <prompt>}]}]}` |
| Timeouts | connect 5 s, read 5 minutes (LLM responses are slow) |

`GEMINI_API_KEY` is read from the environment or from a `.env` file in `aiService`, loaded at startup by `java-dotenv`. The key is not in the repository; `.env` is git-ignored.

### Classes

| Class | Role |
| --- | --- |
| `ActivityMessageListener` | Kafka entry point; saves the result |
| `ActivityAiService` | Builds the prompt, calls `GeminiService`, parses the answer into a `Recommendation` |
| `GeminiService` | Thin wrapper over the client |
| `GeminiClient` | Sends the HTTP request, returns the raw response body as a string |
| `GeminiConfig` | Builds the `geminiRestClient` bean (base URL, API-key header, timeouts) |

### Prompt and parsing

The prompt gives Gemini the activity (`type`, `duration`, `caloriesBurned`, `additionalMetrics`) and asks for one exact JSON shape: `analysis` (`overall`, `pace`, `heartRate`, `caloriesBurned`), `improvements` (`area`, `recommendation`), `suggestions` (`workout`, `description`) and `safety` (list of strings).

`ActivityAiService.processAiResponse`:

1. Reads `candidates[0].content.parts[*].text` and joins all parts, since Gemini can split one answer across parts.
2. Strips a surrounding `json` code fence if present.
3. Parses the text as JSON and maps it to a `Recommendation`:

| Recommendation field | Built from |
| --- | --- |
| `recommendation` | the `analysis` sections joined as `Overall: …`, `Pace: …`, `Heart Rate: …`, `Calories: …` |
| `improvements` | each item as `area: recommendation` |
| `suggestions` | each item as `workout: description` |
| `safetyMeasures` | the `safety` strings |
| `activityId`, `userId`, `activityType` | copied from the consumed `Activity` |

An empty list gets a placeholder such as "No specific suggestions provided".

**Fallback:** if parsing throws (invalid JSON, missing `candidates`), the stack trace is printed and a default recommendation is saved: "Unable to generate detailed analysis" with generic improvement, suggestion and safety text. A malformed Gemini answer therefore still produces a stored recommendation, with generic content.

## Request flows

### Track an activity and generate a recommendation

```mermaid
sequenceDiagram
    participant C as Client
    participant A as activityService
    participant U as userService
    participant M as MongoDB (activities)
    participant K as Kafka
    participant R as aiService
    participant G as Gemini
    participant D as MongoDB (recommendations)
    C->>A: POST /api/v1/activities
    A->>A: validate body
    A->>U: GET /users/{userId}/validate
    U-->>A: true / false
    alt user exists
        A->>M: save Activity
        A->>K: publish Activity (key = userId)
        A-->>C: 201 Created
        K-->>R: deliver Activity
        R->>G: generateContent(prompt)
        G-->>R: JSON answer
        R->>D: save Recommendation
    else user missing
        A-->>C: 404
    else userService down or slow
        A-->>C: 503
    end
```

The `201` is returned as soon as the activity is saved and published. The recommendation appears later, after Gemini answers.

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

`GET /recommendations/activity/{activityId}` does not call `userService`; it is a single MongoDB lookup. Right after tracking an activity it returns 404 until the recommendation has been generated.

## Cross-cutting conventions

- **Layering** in every service: controller, service, mapper (MapStruct), repository, plus DTOs and a `GlobalExceptionHandler`.
- **Response envelope** `{ success, error, message, data }`. Each service has its own copy (`UserApiResponse`, `TrackActivityApiResponse`, `RecommendationApiResponse`).
- **Validation** with Bean Validation on request DTOs; failures return `400` with `field: message` entries sorted and joined by `; `.
- **Auditing** `createdAt` and `updatedAt` are filled automatically by JPA auditing (userService) or `@EnableMongoAuditing` (Mongo services).
- **Logging** with SLF4J (`@Slf4j`) in the Kafka listener and AI service classes.
- **Stack**: Java 21, Spring Boot 4.2.0 (all four modules' `pom.xml`), Spring Cloud 2026.0.0 for Eureka, Spring for Apache Kafka, Spring Data MongoDB, Lombok, MapStruct.

## Not built yet

- API gateway, authentication and authorization (all endpoints are open).
- A way to read back the generated analysis text: `Recommendation.recommendation` and `activityType` are stored, but the response DTO does not return them.
- Retry or dead-letter handling for failed Kafka processing or failed Gemini calls; failures are logged and dropped.
- Retry, circuit breaker or fallback on the userService calls.
- Duplicate protection: a redelivered activity message would generate and store another recommendation.
- Docker or compose files; the services and their infrastructure are run individually.
