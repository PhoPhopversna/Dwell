# common-kafka

Shared Kafka setup for Dwell services (Maven module, no port). A service adds the dependency and gets the same Kafka behaviour as every other service; its own topics, events, listeners and publishers stay in the service.

```xml
<dependency>
    <groupId>com.neo</groupId>
    <artifactId>common-kafka</artifactId>
    <version>${project.version}</version>
</dependency>
```

Used by: product-catalog.

## What every service gets

Spring Boot builds the Kafka clients from `spring.kafka` as usual. `DwellKafkaAutoConfiguration` adds the settings the code depends on, so they never sit in `application.yml` as class names:

| What | How | Why |
|---|---|---|
| JSON records with type headers, string keys | `StringSerializer` / `JsonSerializer` (+ type header) | Consumers pick the event class from the header |
| Only trusted event classes are deserialized | `ErrorHandlingDeserializer` wrapping `JsonDeserializer`, trusted packages from `app.kafka.trusted-packages` | No arbitrary classes from a record; an unreadable record goes to the DLT instead of blocking its partition |
| Correlation id through Kafka | `CorrelationIdProducerInterceptor` (header on every record), `CorrelationIdRecordInterceptor` (header back into the MDC in listeners, one log line per record) | One request id from the HTTP call to the listener's logs ([LOGGING.md](../LOGGING.md)) |
| Manual acks | `kafkaListenerContainerFactory` with `MANUAL_IMMEDIATE`, auto-commit off | Listeners take an `Acknowledgment` and commit each record themselves |
| One retry policy for every listener | `@DwellRetryableTopic` on a listener: attempts and backoff from `app.kafka.retry`, `-retry-N` topics, then `<topic>.DLT` | No retry settings copied onto each listener |
| Non-blocking retries | `DwellKafkaRetryAutoConfiguration`: no in-place retries, a record that can't be deserialized goes to the DLT as its original bytes, forwarded records committed | Each attempt happens exactly once; nothing is forwarded twice after a restart |
| Topics created at startup | `app.kafka.topics` → `NewTopic`s; existing topics are left as they are | Works on a Kafka with topic auto-creation off (production) |

Everything else (bootstrap servers, SSL, acks, group id, offset reset, concurrency, ...) still comes from `spring.kafka`, so a service tunes it there.

**Replacing a piece:** each one backs off when the service defines its own bean of that kind: a `RecordInterceptor`, a bean named `kafkaListenerContainerFactory`, or a `RetryTopicConfigurationSupport`.

## Configuration (`app.kafka`)

| Key | Default | What |
|---|---|---|
| `trusted-packages` | empty (startup warning) | Packages whose classes consumers may deserialize, e.g. `[com.neo.event]` |
| `default-partitions` | 3 | Partitions of a topic that doesn't set its own |
| `default-replicas` | 1 | Replicas of a topic that doesn't set its own |
| `topics.<key>.name` | required | Topic name. Code refers to it as `${app.kafka.topics.<key>.name}` |
| `topics.<key>.partitions` / `.replicas` | the defaults | Per topic |
| `topics.<key>.dlt` | false | Also create `<name>.DLT`. Only for topics without a `@RetryableTopic`: that annotation creates its own retry and DLT topics |
| `retry.attempts` | 4 | Attempts before the DLT (1 = no retry). Must be at least 1 |
| `retry.delay-ms` | 60000 | Wait before the first retry |
| `retry.multiplier` | 5 | Each further wait is this many times longer (at least 1) |
| `retry.max-delay-ms` | 1800000 | Longest wait (not below `delay-ms`) |

A topic without a `name` stops startup with `app.kafka.topics.<key>.name must be set`; a retry policy that can't work stops it with `app.kafka.retry: ...` listing every problem. With the defaults a failing record is retried after 1, 5 and 25 minutes, then goes to the DLT.

product-catalog, for example:

```yaml
app:
  kafka:
    trusted-packages: [com.neo.event]
    default-partitions: ${KAFKA_TOPIC_PARTITIONS:3}
    default-replicas: ${KAFKA_TOPIC_REPLICAS:1}
    topics:
      image-uploaded: { name: product-image-uploaded }
      image-deleted:  { name: product-image-deleted }
```

Code looks a topic name up with `DwellKafkaProperties.topic("image-uploaded")`, which fails with `app.kafka.topics.image-uploaded.name is not set` when it's missing (product-catalog does it once, in `ImageEvents`). Annotations keep the placeholder `${app.kafka.topics.<key>.name}`.

## Adding Kafka to a service

1. Add the dependency above.
2. Set `spring.kafka.bootstrap-servers` (e.g. `${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}`) and `app.kafka.trusted-packages` (your event package).
3. List the topics the service sends to or reads under `app.kafka.topics`.
4. Send with `KafkaTemplate<String, Object>`; listen with `@KafkaListener(topics = "${app.kafka.topics.<key>.name}", groupId = "...")` and a method taking the event and an `Acknowledgment` (call `ack.acknowledge()` when done). Add `@DwellRetryableTopic` for retries and a DLT, and a `@DltHandler` method in the same class for the dead letters. A listener that needs a different policy uses Spring's `@RetryableTopic` directly.

**Keep new configuration classes top-level and listed in AutoConfiguration.imports.** Services have their application class in `com.neo`, so their component scan covers this module too; Spring Boot keeps only listed auto-configurations out of it. A nested `@Configuration` gets picked up by the scan and can back off from itself: that happened to the retry setup once, and Spring Kafka's default retry setup ran instead (`ComponentScannedServiceTest` guards it).

## Code map

| Package | What |
|---|---|
| `com.neo.common.kafka` | `DwellKafkaProperties` (`app.kafka`), `DwellRetryableTopic`, `CorrelationIdProducerInterceptor`, `CorrelationIdRecordInterceptor` |
| `com.neo.common.kafka.autoconfigure` | `DwellKafkaAutoConfiguration` (clients, listeners, topics), `DwellKafkaRetryAutoConfiguration` (retries), both registered in `META-INF/spring/...AutoConfiguration.imports`) |

## Tests (16)

`mvn -pl common-kafka test`, no broker needed. Details: [common-kafka tests](../testing/common-kafka.md).
