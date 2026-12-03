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
6. Map the saved document to the response DTO (with `id`, `createdAt`, `updatedAt`) and return `201`.

The rule is **validate first, store only if valid**. The service fails closed: if it cannot verify the user, it refuses to write.

## aiService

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

- Generating recommendations. `aiService` has no write path and no call to an AI model, so the `recommendations` collection is only populated if documents are inserted by other means.
- Triggering anything when an activity is tracked (no events, no call from `activityService` to `aiService`).
- Reading, updating or deleting activities.
- Login and token issuing.
