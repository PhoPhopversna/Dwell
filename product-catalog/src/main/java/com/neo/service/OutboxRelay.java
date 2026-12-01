package com.neo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.config.OutboxProperties;
import com.neo.entity.OutboxEvent;
import com.neo.logging.context.CorrelationContext;
import com.neo.repository.OutboxEventRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
public class OutboxRelay {

  private final OutboxEventRepository outboxEventRepository;
  private final OutboxProperties outboxProperties;
  private final KafkaPublisher kafkaPublisher;
  private final ObjectMapper objectMapper;
  private final List<String> trustedPackages;

  public OutboxRelay(
      OutboxEventRepository outboxEventRepository,
      OutboxProperties outboxProperties,
      KafkaPublisher kafkaPublisher,
      ObjectMapper objectMapper,
      DwellKafkaProperties kafkaProperties) {
    this.outboxEventRepository = outboxEventRepository;
    this.outboxProperties = outboxProperties;
    this.kafkaPublisher = kafkaPublisher;
    this.objectMapper = objectMapper;
    this.trustedPackages = kafkaProperties.getTrustedPackages();
  }

  @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:1000}")
  @Transactional
  public void sendBatch() {
    if (!outboxProperties.enabled()) {
      return;
    }
    List<OutboxEvent> rows = outboxEventRepository.lockUnsent(outboxProperties.batchSize());
    for (OutboxEvent row : rows) {
      boolean[] sent = new boolean[1];
      // Every line about this row carries its correlation id, so one search shows its whole story
      withCorrelationId(row, () -> sent[0] = trySend(row));
      if (!sent[0]) {
        // Stop here: a later event for the same key must not overtake this one
        return;
      }
    }
  }

  @Scheduled(fixedDelayString = "${app.outbox.cleanup-interval-ms:3600000}")
  @Transactional
  public void deleteOldSent() {
    if (!outboxProperties.enabled()) {
      return;
    }
    Instant before = Instant.now().minus(Duration.ofDays(outboxProperties.keepSentDays()));
    int deleted = outboxEventRepository.deleteSentBefore(before);
    if (deleted > 0) {
      log.info("Deleted {} outbox events sent before {}", deleted, before);
    }
  }

  private boolean trySend(OutboxEvent row) {
    try {
      Object event = objectMapper.readValue(row.getPayload(), eventClass(row.getType()));
      kafkaPublisher.sendAndWait(row.getTopic(), row.getMessageKey(), event);
    } catch (Exception e) {
      recordFailure(row, e);
      return false;
    }
    row.setSentAt(Instant.now());
    if (row.getAttempts() > 0) {
      log.info(
          "Outbox event {} to {} sent after {} failed attempts",
          row.getId(),
          row.getTopic(),
          row.getAttempts());
    } else {
      log.debug("Outbox event {} sent to {}", row.getId(), row.getTopic());
    }
    return true;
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

  private void recordFailure(OutboxEvent row, Exception e) {
    Throwable cause = e.getCause() != null ? e.getCause() : e;
    int attempts = row.getAttempts() + 1;
    row.setAttempts(attempts);
    row.setLastError(cause.getClass().getSimpleName() + ": " + cause.getMessage());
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
}
