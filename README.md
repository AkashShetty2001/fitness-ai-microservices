# Fitness Microservices Application

A microservices-based fitness application built with Spring Boot, demonstrating modern backend architecture and best practices.

## Microservices

| Service | Port | Datastore | Role |
|---------|------|-----------|------|
| **eureka-server** | 8761 | none | Service registry |
| **userService** | 8081 | PostgreSQL | User registration, profiles, user validation |
| **activityService** | 8082 | MongoDB | Tracks user activities and publishes them to Kafka |
| **aiService** | 8083 | MongoDB | Consumes activity events, generates recommendations with Gemini, serves them |

### How it fits together

1. A client tracks an activity with `POST /api/v1/activities` on `activityService`.
2. `activityService` asks `userService` whether the user exists, saves the activity, and publishes it to the Kafka topic `activity-events`.
3. `aiService` consumes the event, asks the Gemini API for an analysis, and stores the result as a recommendation.
4. The client reads recommendations from `aiService`.

Services find each other through Eureka. See [docs/architecture.md](docs/architecture.md) for diagrams and details.

## Tech Stack

- Java 21
- Spring Boot 4.2.0, Spring Cloud 2026.0.0
- Eureka (service discovery)
- Apache Kafka (Spring for Apache Kafka)
- PostgreSQL, Flyway (schema migrations), JPA/Hibernate
- MongoDB (Spring Data MongoDB)
- Google Gemini API (REST)
- Lombok
- MapStruct
- Spring Security Crypto (BCrypt password hashing)
- Maven

## Getting Started

### Prerequisites
- Java 21+
- Maven
- PostgreSQL
- MongoDB on `localhost:27017`
- Kafka broker on `localhost:9092`
- A Gemini API key

### Configuration

Each service reads its settings from `application.yaml`. Secrets are supplied through environment variables or a git-ignored `.env` file in the service directory.

| Service | Variable | Purpose |
|---------|----------|---------|
| `userService` | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL connection |
| `aiService` | `GEMINI_API_KEY` | Gemini API authentication |
| `activityService`, `aiService`, `userService` | `EUREKA_URL` (optional) | Defaults to `http://localhost:8761/eureka/` |

The Gemini model is set by `gemini.api.model` in `aiService/src/main/resources/application.yaml`.

### Run

Start the infrastructure (PostgreSQL, MongoDB, Kafka), then each service in this order, from its own directory:

```bash
cd eureka-server && mvn spring-boot:run
cd userService && mvn spring-boot:run
cd activityService && mvn spring-boot:run
cd aiService && mvn spring-boot:run
```

## API Reference

| Service | Method | Endpoint | Description |
|---------|--------|----------|-------------|
| userService | POST | `/api/v1/users/register` | Register a new user |
| userService | GET | `/api/v1/users/{userId}` | Get a user profile |
| userService | GET | `/api/v1/users/{userId}/validate` | Check a user exists (used by other services) |
| activityService | POST | `/api/v1/activities` | Track an activity |
| aiService | GET | `/api/v1/recommendations/user/{userId}` | List a user's recommendations |
| aiService | GET | `/api/v1/recommendations/activity/{activityId}` | Get the recommendation for an activity |

Full request and response details for every endpoint are in [docs/api.md](docs/api.md).

### User Service

#### Register a user

**Request**

```json
{
  "firstName": "John",
  "lastName": "Doe",
  "emailId": "john.doe@example.com",
  "password": "secret123"
}
```

| Field       | Rules                              |
|-------------|------------------------------------|
| `firstName` | Required, max 255 characters       |
| `lastName`  | Optional, max 255 characters       |
| `emailId`   | Required, valid email, max 255 characters, unique |
| `password`  | Required, 8-72 characters          |

**Response** — `201 Created`

```json
{
  "success": true,
  "error": null,
  "message": "User registered successfully",
  "data": {
    "id": 1,
    "firstName": "John",
    "lastName": "Doe",
    "emailId": "john.doe@example.com",
    "role": "USER",
    "createdAt": "2026-10-10T12:00:00"
  }
}
```

**Errors**

| Status | Cause                                        |
|--------|----------------------------------------------|
| 400    | Validation failure (details in `error`)      |
| 409    | A user with this email already exists        |

#### Get a user profile

`GET /api/v1/users/{userId}`

**Response** — `200 OK`

```json
{
  "success": true,
  "error": null,
  "message": "User profile retrieved successfully",
  "data": {
    "id": 1,
    "firstName": "John",
    "lastName": "Doe",
    "emailId": "john.doe@example.com",
    "role": "USER"
  }
}
```

The password is never returned.

**Errors**

| Status | Cause                          |
|--------|--------------------------------|
| 404    | No user exists with this ID    |

### Activity Service

`POST /api/v1/activities` stores an activity for an existing user and returns `201`. The activity is then published to Kafka; the recommendation is generated afterwards, so it may take a moment to appear. Errors: `400` validation, `404` unknown user, `503` userService unavailable.

### AI Service

`GET /api/v1/recommendations/user/{userId}` returns the user's recommendations, newest first (empty list if none). `GET /api/v1/recommendations/activity/{activityId}` returns the newest recommendation for an activity, or `404` if none has been generated.

## Architecture

- Independent services, each with its own database
- Service discovery with Eureka and client-side load balancing
- Synchronous HTTP for user validation; asynchronous Kafka events for activities
- Recommendations generated from the Gemini API and persisted in MongoDB
- Entity-based schema design with BaseEntity for auditing
- Soft deletes for data preservation (userService)
- Database migrations with Flyway
- Consistent `{ success, error, message, data }` response envelope

## Documentation

See the [docs](docs/README.md) folder: architecture, data model, API, business logic, design trade-offs, and notes on the libraries used.
