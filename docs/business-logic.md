# Business Logic

What each service does with a request, in order. Class and method names are from the code.

## userService

### Register: `UserService.registerUser` (transactional)

1. Bean Validation on `RegisterUserRequestDto` (controller `@Valid`).
2. Normalize the email: trim and lower-case.
3. `existsByEmailId` is true: `UserAlreadyExistsException` (409).
4. Map the DTO to a `User`. `role` is not mapped from the request, so it defaults to `USER`.
5. Hash the password with BCrypt and set it on the entity.
6. Save and return the response DTO (no password).

A concurrent duplicate that slips past step 3 is stopped by the unique constraint and returned as 409 via `DataIntegrityViolationException`.

### Profile: `UserService.getUserProfile`

`findById` (soft-deleted users are hidden), else `UserNotFoundException` (404). Map to a DTO without the password.

### Validate: `UserService.existsById`

`userRepository.existsById(userId)`. Returns a plain boolean. A non-existent or soft-deleted user is `false`, not an error.

## activityService

### Track activity: `ActivityService.trackActivity`

1. Bean Validation on `TrackActivityRequestDto` (`userId`, `type`, `startTime` required; `duration`, `caloriesBurned` zero or positive).
2. `userServiceClient.userExists(userId)`: a synchronous HTTP call to userService.
3. Not found: `InvalidUserException` (404). **Nothing is saved.**
4. userService unavailable or slow: `UserServiceUnavailableException` (503). **Nothing is saved.**
5. Map the DTO to an `Activity` and `activityRepository.save`.
6. Publish the saved `Activity` to the Kafka topic `activity-events`, keyed by `userId`.
7. Map the saved document to the response DTO (with `id`, `createdAt`, `updatedAt`) and return `201`.

The rule is **validate first, store only if valid**. The service fails closed: if it cannot verify the user, it refuses to write.

The publish in step 6 is asynchronous. An exception thrown by `send` is rethrown as a `RuntimeException` (after the activity is already saved); a delivery failure reported later is not observed. The `201` does not mean a recommendation exists yet.

## aiService

### Generate a recommendation: `ActivityMessageListener` and `ActivityAiService`

Triggered by a Kafka message, not by an HTTP request.

1. `ActivityMessageListener.processActivity` receives an `Activity` from topic `activity-events` (group `activity-processor-group`).
2. `ActivityAiService` builds a prompt from the activity's `type`, `duration`, `caloriesBurned` and `additionalMetrics`, asking for a fixed JSON structure.
3. `GeminiService` and `GeminiClient` send it to Gemini (`POST /models/{model}:generateContent`, header `x-goog-api-key`, read timeout 5 minutes).
4. The answer's text parts are joined, any code fence is stripped, and the JSON is mapped to a `Recommendation`: `recommendation` text from the `analysis` sections, `improvements` as `area: recommendation`, `suggestions` as `workout: description`, and `safetyMeasures` from `safety`.
5. If parsing fails, a default recommendation ("Unable to generate detailed analysis" plus generic advice) is built instead.
6. `recommendationRepository.save` stores it.

If the Gemini call itself fails (`RestClientException`), the error is logged and the message is dropped: nothing is saved and nothing is retried, so repeated deliveries do not burn API quota.

The user is not re-validated here. `activityService` already validated the user before publishing.

### User recommendations: `RecommendationService.getUserRecommendations`

1. Validate the path `userId` (not null, positive).
2. `userServiceClient.userExists(userId)`.
3. Not found: `InvalidUserException` (404). Unavailable: `UserServiceUnavailableException` (503).
4. `findByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId)`.
5. Map to DTOs and return. An existing user with no recommendations gets `200` and an empty list.

### Activity recommendation: `RecommendationService.getActivityRecommendation`

1. Validate the path `activityId` (not blank).
2. `findFirstByActivityIdAndDeletedAtIsNullOrderByCreatedAtDesc(activityId)`.
3. Nothing found: `RecommendationNotFoundException` (404). Otherwise return the newest.

There is **no user check and no activity check** here. The recommendation is keyed by `activityId`; if one exists, the activity existed when it was created.

## `UserServiceClient.userExists` (same in both callers)

```text
GET http://userService/api/v1/users/{userId}/validate     (connect 2 s, read 3 s)
  200 body true      -> true
  200 body false/404 -> false
  5xx                -> UserServiceUnavailableException
  I/O error, timeout -> UserServiceUnavailableException
```

## Error handling summary

| Exception | HTTP | Raised in |
| --- | --- | --- |
| `MethodArgumentNotValidException` | 400 | all services (request validation) |
| `UserAlreadyExistsException`, `DataIntegrityViolationException` | 409 | userService |
| `UserNotFoundException` | 404 | userService |
| `InvalidUserException` | 404 | activityService, aiService |
| `RecommendationNotFoundException` | 404 | aiService |
| `UserServiceUnavailableException` | 503 | activityService, aiService |

## What does not exist yet

- Retry or dead-letter handling for Kafka messages or Gemini calls.
- Protection against processing the same activity twice.
- Returning the generated analysis text (`recommendation`) and `activityType` through the API; they are stored but not in the response DTO.
- Reading, updating or deleting activities.
- Login and token issuing.
