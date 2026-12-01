package com.neo.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.outbox")
public record OutboxProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("1000") long pollIntervalMs,
    @DefaultValue("50") int batchSize,
    @DefaultValue("5000") long sendTimeoutMs,
    @DefaultValue("3600000") long cleanupIntervalMs,
    @DefaultValue("7") int keepSentDays,
    @DefaultValue("10") int warnAfterAttempts,
    @DefaultValue("2000") long pauseInitialMs,
    @DefaultValue("60000") long pauseMaxMs) {

  public OutboxProperties {
    List<String> problems = new ArrayList<>();
    if (pollIntervalMs < 1) {
      problems.add("poll-interval-ms must be positive");
    }
    if (batchSize < 1) {
      problems.add("batch-size must be at least 1");
    }
    if (sendTimeoutMs < 1000) {
      problems.add("send-timeout-ms must be at least 1000");
    }
    if (cleanupIntervalMs < 1) {
      problems.add("cleanup-interval-ms must be positive");
    }
    if (keepSentDays < 1) {
      problems.add("keep-sent-days must be at least 1");
    }
    if (warnAfterAttempts < 1) {
      problems.add("warn-after-attempts must be at least 1");
    }
    if (pauseInitialMs < 100) {
      problems.add("pause-initial-ms must be at least 100");
    }
    if (pauseMaxMs < pauseInitialMs) {
      problems.add("pause-max-ms must not be below pause-initial-ms");
    }
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException("app.outbox: " + String.join("; ", problems));
    }
  }
}
