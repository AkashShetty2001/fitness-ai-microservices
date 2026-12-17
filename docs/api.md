# API Overview

Six endpoints in total across three services. All return JSON. Detailed request/response pages for the user endpoints are in [api-quick-reference](api-quick-reference/).

| # | Service | Method | Path | Success | Error statuses |
| --- | --- | --- | --- | --- | --- |
| 1 | userService | POST | `/api/v1/users/register` | 201 | 400, 409 |
| 2 | userService | GET | `/api/v1/users/{userId}` | 200 | 404 |
| 3 | userService | GET | `/api/v1/users/{userId}/validate` | 200 | none from the code |
| 4 | activityService | POST | `/api/v1/activities` | 201 | 400, 404, 503 |
| 5 | aiService | GET | `/api/v1/recommendations/user/{userId}` | 200 | 400, 404, 503 |
| 6 | aiService | GET | `/api/v1/recommendations/activity/{activityId}` | 200 | 400, 404 |

Endpoint #3 is internal in practice: only the other services call it.

Base URLs when run locally: userService `http://localhost:8081`, activityService `http://localhost:8082`, aiService `http://localhost:8083`.

## Response envelope

All endpoints except #3 return:

```json
{ "success": true, "error": null, "message": "…", "data": { } }
```

On failure `success` is `false`, `error` holds the text, and `message` and `data` are `null`. Endpoint #3 returns a bare JSON boolean.

---

## 1. Register a user

`POST /api/v1/users/register`. Full detail: [post-register.md](api-quick-reference/post-register.md).

Body: `firstName` (required), `lastName`, `emailId` (required, valid email, unique), `password` (8-72 chars). Returns `201` with the new user (`id`, names, `emailId`, `role`, `createdAt`), never the password.

## 2. Get a user profile

`GET /api/v1/users/{userId}`. Full detail: [get-user-profile.md](api-quick-reference/get-user-profile.md).

Returns `200` with `id`, `firstName`, `lastName`, `emailId`, `role`; `404` if no active user has that ID.

## 3. Validate a user (internal)

`GET /api/v1/users/{userId}/validate`

Returns `200` with a bare `true` or `false` depending on whether an active (not soft-deleted) user has that ID. Used by activityService and aiService before they act on a `userId`.

## 4. Track an activity

`POST /api/v1/activities`

```json
{
  "userId": 1,
  "type": "RUNNING",
  "duration": 30,
  "caloriesBurned": 300,
  "startTime": "2026-12-03T07:30:00",
  "additionalMetrics": { "distanceKm": 5.2 }
}
```

| Field | Rules |
| --- | --- |
| `userId` | required |
| `type` | required, one of the `ActivityType` values |
| `duration` | optional, zero or positive |
| `caloriesBurned` | optional, zero or positive |
| `startTime` | required, ISO local date-time |
| `additionalMetrics` | optional free-form map |

`201` response `data`: `id`, `userId`, `type`, `duration`, `caloriesBurned`, `startTime`, `additionalMetrics`, `createdAt`, `updatedAt`. Message: `Activity tracked successfully`.

Side effect: after saving, the activity is published to the Kafka topic `activity-events`. `aiService` consumes it, asks Gemini for a recommendation and stores it. This happens after the response is returned, so the recommendation endpoints (#5, #6) may return an empty list or `404` for a short while after tracking. If the Gemini call fails, no recommendation is ever created for that activity.

| Status | Cause |
| --- | --- |
| 400 | Validation failure; `error` lists `field: message` entries |
| 404 | `User with ID <id> does not exist` |
| 503 | `User service is currently unavailable` (down, timeout, or 5xx) |

## 5. Get a user's recommendations

`GET /api/v1/recommendations/user/{userId}`

`userId` must be a positive number. `200` returns a list, newest first; the list is empty when the user has none. Message: `User recommendations retrieved successfully`.

Each item:

```json
{
  "id": "…",
  "activityId": "…",
  "userId": 1,
  "improvements": ["…"],
  "safetyMeasures": ["…"],
  "suggestions": ["…"],
  "createdAt": "2026-12-03T08:00:00"
}
```

| Status | Cause |
| --- | --- |
| 400 | `userId` missing or not positive |
| 404 | `User with ID <id> does not exist` |
| 503 | `User service is currently unavailable` |

## 6. Get a recommendation for an activity

`GET /api/v1/recommendations/activity/{activityId}`

Returns one recommendation (same shape as above): the newest non-deleted one for that activity. Message: `Activity recommendation retrieved successfully`. Does not call userService.

| Status | Cause |
| --- | --- |
| 400 | `activityId` blank |
| 404 | `No recommendation found for activity with ID <id>` |

## Known gaps

- A non-numeric `userId` (for example `/user/abc`) is not handled by any custom handler in aiService, so it falls through to Spring's default error response rather than the envelope.
- Recommendations are created only by the Kafka listener in aiService; no endpoint creates them. None lists or fetches activities.
- The stored analysis text (`recommendation`) and `activityType` are not included in the recommendation responses.
- The Gemini call and the Kafka path have no HTTP endpoint of their own; they are internal.
- No authentication on any endpoint.
