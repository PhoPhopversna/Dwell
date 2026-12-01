package com.neo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.config.OutboxProperties;
import com.neo.entity.OutboxEvent;
import com.neo.logging.context.CorrelationContext;
import com.neo.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.KafkaException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Sends committed outbox rows to Kafka in order (docs/services/product-catalog.md#outbox). */
@Slf4j
@Component
public class OutboxRelay {

  enum Outcome {
    SENT,
    PARKED,
    KAFKA_UNREACHABLE
  }

  private final OutboxEventRepository outboxEventRepository;
  private final OutboxProperties outboxProperties;
  private final KafkaPublisher kafkaPublisher;
  private final ObjectMapper objectMapper;
  private final List<String> trustedPackages;
  private final TransactionTemplate transactionTemplate;
  private final Clock clock;

  // Pause state: only the scheduler thread touches it
  private Instant pausedUntil = Instant.MIN;
  private Duration backoff = Duration.ZERO;

  @Autowired
  public OutboxRelay(
      OutboxEventRepository outboxEventRepository,
      OutboxProperties outboxProperties,
      KafkaPublisher kafkaPublisher,
      ObjectMapper objectMapper,
      DwellKafkaProperties kafkaProperties,
      TransactionTemplate transactionTemplate) {
    this(
        outboxEventRepository,
        outboxProperties,
        kafkaPublisher,
        objectMapper,
        kafkaProperties,
        transactionTemplate,
        Clock.systemUTC());
  }

  OutboxRelay(
      OutboxEventRepository outboxEventRepository,
      OutboxProperties outboxProperties,
      KafkaPublisher kafkaPublisher,
      ObjectMapper objectMapper,
      DwellKafkaProperties kafkaProperties,
      TransactionTemplate transactionTemplate,
      Clock clock) {
    this.outboxEventRepository = outboxEventRepository;
    this.outboxProperties = outboxProperties;
    this.kafkaPublisher = kafkaPublisher;
    this.objectMapper = objectMapper;
    this.trustedPackages = kafkaProperties.getTrustedPackages();
    this.transactionTemplate = transactionTemplate;
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:1000}")
  public void sendBatch() {
    if (!outboxProperties.enabled() || isPaused()) {
      return; // paused: no transaction, no query until the backoff is over
    }
    Outcome result = transactionTemplate.execute(status -> sendRows());
    if (result == Outcome.KAFKA_UNREACHABLE) {
      pause();
    } else if (result == Outcome.SENT) {
      resume();
    }
  }

  @Scheduled(fixedDelayString = "${app.outbox.cleanup-interval-ms:3600000}")
  @Transactional
  public void deleteOldSent() {
    if (!outboxProperties.enabled()) {
      return;
    }
    Instant before = clock.instant().minus(Duration.ofDays(outboxProperties.keepSentDays()));
    int deleted = outboxEventRepository.deleteSentBefore(before);
    if (deleted > 0) {
      log.info("Deleted {} outbox events sent before {}", deleted, before);
    }
  }

  boolean isPaused() {
    return clock.instant().isBefore(pausedUntil);
  }

  /** SENT if at least one row went out, KAFKA_UNREACHABLE if Kafka stopped the batch. */
  private Outcome sendRows() {
    Outcome batch = null;
    for (OutboxEvent row : outboxEventRepository.lockUnsent(outboxProperties.batchSize())) {
      Outcome[] outcome = new Outcome[1];
      // Every line about this row carries its correlation id, so one search shows its whole story
      withCorrelationId(row, () -> outcome[0] = trySend(row));
      if (outcome[0] == Outcome.KAFKA_UNREACHABLE) {
        // Stop here: a later event for the same key must not overtake this one
        return Outcome.KAFKA_UNREACHABLE;
      }
      if (outcome[0] == Outcome.SENT) {
        batch = Outcome.SENT;
      }
    }
    return batch;
  }

  private Outcome trySend(OutboxEvent row) {
    Object event;
    try {
      event = objectMapper.readValue(row.getPayload(), eventClass(row.getType()));
    } catch (Exception e) {
      park(row, e);
      return Outcome.PARKED;
    }
    try {
      kafkaPublisher.sendAndWait(row.getTopic(), row.getMessageKey(), event);
    } catch (Exception e) {
      if (e instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      Throwable cause = rootKafkaCause(e);
      if (isPermanent(cause)) {
        park(row, cause);
        return Outcome.PARKED;
      }
      recordFailure(row, cause);
      return Outcome.KAFKA_UNREACHABLE;
    }
    row.setSentAt(clock.instant());
    if (row.getAttempts() > 0) {
      log.info(
          "Outbox event {} to {} sent after {} failed attempts",
          row.getId(),
          row.getTopic(),
          row.getAttempts());
    } else {
      log.debug("Outbox event {} sent to {}", row.getId(), row.getTopic());
    }
    return Outcome.SENT;
  }

  /** Errors about this record, not about Kafka: retrying can never help. */
  private static boolean isPermanent(Throwable cause) {
    return cause instanceof RecordTooLargeException
        || cause instanceof SerializationException
        || cause instanceof InvalidTopicException;
  }

  private static Throwable rootKafkaCause(Throwable e) {
    Throwable t = e;
    while ((t instanceof ExecutionException || t instanceof KafkaException)
        && t.getCause() != null) {
      t = t.getCause();
    }
    return t;
  }

  // The stored id goes into the MDC: log lines and the producer interceptor's header use it
  private static void withCorrelationId(OutboxEvent row, Runnable task) {
    if (row.getCorrelationId() == null) {
      task.run();
    } else {
      CorrelationContext.runWith(row.getCorrelationId(), task);
    }
  }

  /** Only event classes from app.kafka.trusted-packages, never an arbitrary stored class name. */
  private Class<?> eventClass(String type) throws ClassNotFoundException {
    boolean trusted =
        trustedPackages.stream()
            .anyMatch(
                p -> type.startsWith(p + ".") && !type.substring(p.length() + 1).contains("."));
    if (!trusted) {
      throw new IllegalStateException(
          "Outbox event type " + type + " is not in app.kafka.trusted-packages");
    }
    return Class.forName(type);
  }

  private void park(OutboxEvent row, Throwable cause) {
    row.setAttempts(row.getAttempts() + 1);
    row.setLastError(describe(cause));
    row.setFailedAt(clock.instant());
    log.error(
        "Outbox event {} to {} parked, it can never be sent: {}",
        row.getId(),
        row.getTopic(),
        row.getLastError());
  }

  private void recordFailure(OutboxEvent row, Throwable cause) {
    int attempts = row.getAttempts() + 1;
    row.setAttempts(attempts);
    row.setLastError(describe(cause));
    // One INFO, one WARN, then DEBUG: a long Kafka outage doesn't flood the logs
    if (attempts == 1) {
      log.info(
          "Outbox event {} to {} not sent yet, will retry: {}",
          row.getId(),
          row.getTopic(),
          row.getLastError());
    } else if (attempts == outboxProperties.warnAfterAttempts()) {
      log.warn(
          "Outbox event {} to {} failed {} times, still retrying: {}",
          row.getId(),
          row.getTopic(),
          attempts,
          row.getLastError());
    } else {
      log.debug(
          "Outbox event {} to {} failed {} times: {}",
          row.getId(),
          row.getTopic(),
          attempts,
          row.getLastError());
    }
  }

  private void pause() {
    boolean wasRunning = backoff.isZero();
    Duration initial = Duration.ofMillis(outboxProperties.pauseInitialMs());
    Duration max = Duration.ofMillis(outboxProperties.pauseMaxMs());
    backoff = wasRunning ? initial : min(backoff.multipliedBy(2), max);
    // Up to 20% jitter, so several instances don't all retry at the same moment
    long jitterMs = ThreadLocalRandom.current().nextLong(backoff.toMillis() / 5 + 1);
    pausedUntil = clock.instant().plus(backoff).plusMillis(jitterMs);
    if (wasRunning) {
      log.warn("Kafka unreachable: outbox paused, next try in {} ms", backoff.toMillis());
    } else {
      log.debug("Kafka still unreachable: outbox paused, next try in {} ms", backoff.toMillis());
    }
  }

  private void resume() {
    if (!backoff.isZero()) {
      log.info("Kafka reachable again: outbox resumed");
    }
    backoff = Duration.ZERO;
    pausedUntil = Instant.MIN;
  }

  private static Duration min(Duration a, Duration b) {
    return a.compareTo(b) <= 0 ? a : b;
  }

  private static String describe(Throwable cause) {
    return cause.getClass().getSimpleName() + ": " + cause.getMessage();
  }
}
