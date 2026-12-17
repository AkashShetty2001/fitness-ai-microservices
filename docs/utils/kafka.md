# Kafka

Kafka is a distributed log. Producers append messages to a **topic**; consumers read them at their own pace. The producer does not wait for, or know about, the consumers.

## How it is used here

| Role | Service | Class |
| --- | --- | --- |
| Producer | `activityService` | `ActivityService` sends with `KafkaTemplate<String, Activity>` |
| Consumer | `aiService` | `ActivityMessageListener` with `@KafkaListener` |

Topic `activity-events`; broker `localhost:9092`. See [architecture.md](../architecture.md#event-streaming-with-kafka) for the full flow.

## Concepts used

| Concept | Meaning | In this project |
| --- | --- | --- |
| Topic | Named stream of messages | `activity-events` |
| Partition | A topic is split into ordered partitions | Chosen by the message key |
| Key | Decides the partition; same key, same partition, in order | `userId` as a string |
| Consumer group | Consumers sharing a `group-id` split the partitions between them; each message goes to one member | `activity-processor-group` |
| Offset | A consumer's position in a partition; stored by Kafka per group | Managed by Spring Kafka |
| Serializer / deserializer | Convert objects to bytes and back | `StringSerializer` for keys, `JsonSerializer` for values; `StringDeserializer` and `JsonDeserializer` on the consumer |

## JSON handling

- By default Spring adds a header naming the Java class. activityService turns this off (`spring.json.add.type.headers: false`) because aiService has a different `Activity` class in a different package.
- aiService ignores type headers (`spring.json.use.type.headers: false`) and always reads the value as `com.fitness.aiService.schema.Activity` (`spring.json.value.default.type`). `spring.json.trusted.packages: "*"` allows any package, which is convenient but broader than needed.

## Behaviour to know

- **Sending is asynchronous.** `send` returns before the broker has acknowledged the message.
- **At-least-once delivery.** A message can be delivered more than once, so the consumer should tolerate duplicates. This one does not check for them yet.
- **Errors in the listener.** If the listener throws, Spring Kafka's default error handling retries and then logs and skips. This listener catches `RestClientException` itself so a failed Gemini call is not retried.
- **Ordering.** Guaranteed only within a partition, which is why the key is the user ID.
