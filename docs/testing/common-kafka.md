# common-kafka tests (16)

`mvn -pl common-kafka test`. No broker needed. See the [testing guide](README.md) for the patterns used. Module behaviour: [common-kafka](../services/common-kafka.md).

## `DwellKafkaAutoConfigurationTest` (7)

**Setup:** `ApplicationContextRunner` with `DwellKafkaAutoConfiguration`, `DwellKafkaRetryAutoConfiguration` **and Spring Boot's own `KafkaAutoConfiguration`**, as in a service. No broker: `spring.kafka.admin.auto-create=false`, nothing is sent. Properties: trusted packages `com.example.events,com.example.more`, default partitions 4, topics `orders` and `alerts` (1 partition, with DLT), listener concurrency 2.

| Test | How it works | Checks |
|---|---|---|
| `producersSendJsonWithTypeHeadersAndTheCorrelationId` | Boot's `ProducerFactory` | `StringSerializer` keys, `JsonSerializer` values with type headers, `CorrelationIdProducerInterceptor` |
| `consumersOnlyTrustTheConfiguredPackagesAndNeverAutoCommit` | Boot's `ConsumerFactory` | `StringDeserializer` keys; `ErrorHandlingDeserializer` wrapping `JsonDeserializer`; only the two configured packages trusted; type headers used; auto-commit off |
| `listenersUseManualAcksAndStillGetBootsListenerSettings` | `kafkaListenerContainerFactory` | Ack mode `MANUAL_IMMEDIATE`; concurrency 2 from `spring.kafka.listener`; the record interceptor exists; the retry-topic support is `DwellKafkaRetryAutoConfiguration` |
| `topicsAreDeclaredWithTheirOwnOrTheDefaultSizes` | The `NewTopics` bean | `orders` (4, the default), `alerts` (1, its own), `alerts.DLT` (1) |
| `aTopicWithoutANameStopsStartupWithAClearMessage` | `app.kafka.topics.broken.partitions=2` only | Startup fails with `app.kafka.topics.broken.name must be set` |
| `aRetryPolicyThatCantWorkStopsStartupWithEveryProblem` | `attempts=0`, `delay-ms=60000`, `max-delay-ms=1000` | Startup fails with `app.kafka.retry: attempts must be at least 1; max-delay-ms must not be below delay-ms` |
| `aServiceCanReplaceEachPiece` | The service defines its own `kafkaListenerContainerFactory` and `RecordInterceptor` | Its beans are used; the module's interceptor isn't created |

## `DwellRetryableTopicTest` (2)

| Test | How it works | Checks |
|---|---|---|
| `aListenerWithTheDwellAnnotationGetsTheWholeRetryPolicy` | A method with only `@DwellRetryableTopic`, read the way Spring Kafka reads it (merged annotations) | It has a `@RetryableTopic` with the `app.kafka.retry.*` placeholders, `-retry` / `.DLT` suffixes, index suffixing, `FAIL_ON_ERROR` and the default topic sizes |
| `theAnnotationsFallbacksAreThePropertyDefaults` | `new DwellKafkaProperties()` | Its defaults (4, 60000, 5, 1800000, 3 partitions, 1 replica) equal the annotation's fallbacks |

## `ComponentScannedServiceTest` (1)

**Setup:** a configuration that component-scans `com.neo.common.kafka` with the same filters as `@SpringBootApplication`, as a service in package `com.neo` does, plus the auto-configurations.

| Test | How it works | Checks |
|---|---|---|
| `aServiceScanningComNeoGetsExactlyDwellsRetrySetup` | Start the context | Exactly one `RetryTopicConfigurationSupport`, and it's `DwellKafkaRetryAutoConfiguration`; one `DwellKafkaAutoConfiguration`. Guards the bug where a nested retry configuration was picked up by the scan and Spring Kafka's default ran instead |

## `DwellKafkaPropertiesTest` (2)

| Test | How it works | Checks |
|---|---|---|
| `aTopicIsLookedUpByItsKey` | Topic `image-uploaded` named `product-image-uploaded` | `topic("image-uploaded")` returns the name |
| `aMissingOrNamelessTopicFailsWithTheKeyToSet` | An unknown key, then a topic without a name | `IllegalStateException` naming the property to set |

## `KafkaCorrelationIdTest` (4)

Calls the producer and consumer interceptors directly with hand-built records.

| Test | How it works | Checks |
|---|---|---|
| `producerCopiesRequestIdFromMdcIntoRecordHeader` | MDC `req-42`, send a record | Header `X-Correlation-ID: req-42` |
| `producerNeverOverwritesExistingHeaderAndSkipsWhenNoRequestContext` | Record already has a header; then an empty MDC | Original header kept; no header added without a request |
| `endToEnd_consumerRunsListenerWithTheProducersIdAndClearsItAfterwards` | Produce with `trace-e2e`, clear the MDC (another thread), consume the same headers | Listener runs with `trace-e2e`; MDC empty afterwards |
| `consumerGeneratesIdOnlyForRecordsWithoutOne` | Old record without a header | A new valid id while processing; cleared after a failure too |
