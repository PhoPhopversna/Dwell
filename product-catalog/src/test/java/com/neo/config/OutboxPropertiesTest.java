package com.neo.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class OutboxPropertiesTest {

  private static OutboxProperties bind(Map<String, String> values) {
    return new Binder(new MapConfigurationPropertySource(values))
        .bindOrCreate("app.outbox", OutboxProperties.class);
  }

  @Test
  void nothingSetGivesTheDefaults() {
    OutboxProperties p = bind(Map.of());

    assertThat(p.enabled()).isTrue();
    assertThat(p.pollIntervalMs()).isEqualTo(1000);
    assertThat(p.batchSize()).isEqualTo(50);
    assertThat(p.sendTimeoutMs()).isEqualTo(5000);
    assertThat(p.cleanupIntervalMs()).isEqualTo(3_600_000);
    assertThat(p.keepSentDays()).isEqualTo(7);
    assertThat(p.warnAfterAttempts()).isEqualTo(10);
    assertThat(p.pauseInitialMs()).isEqualTo(2000);
    assertThat(p.pauseMaxMs()).isEqualTo(60000);
  }

  @Test
  void valuesFromYamlOrEnvironmentOverrideTheDefaults() {
    OutboxProperties p =
        bind(
            Map.of(
                "app.outbox.enabled", "false",
                "app.outbox.poll-interval-ms", "250",
                "app.outbox.batch-size", "200"));

    assertThat(p.enabled()).isFalse();
    assertThat(p.pollIntervalMs()).isEqualTo(250);
    assertThat(p.batchSize()).isEqualTo(200);
    assertThat(p.keepSentDays()).isEqualTo(7);
  }

  @Test
  void valuesThatCantWorkStopStartupListingEveryProblem() {
    assertThatThrownBy(
            () -> bind(Map.of("app.outbox.batch-size", "0", "app.outbox.keep-sent-days", "0")))
        .isInstanceOf(BindException.class)
        .rootCause()
        .hasMessage("app.outbox: batch-size must be at least 1; keep-sent-days must be at least 1");
    assertThatThrownBy(
            () ->
                bind(
                    Map.of(
                        "app.outbox.pause-initial-ms", "5000", "app.outbox.pause-max-ms", "1000")))
        .rootCause()
        .hasMessage("app.outbox: pause-max-ms must not be below pause-initial-ms");
  }
}
