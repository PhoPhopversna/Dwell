package com.neo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.config.OutboxProperties;
import com.neo.entity.OutboxEvent;
import com.neo.event.ProductImageUploadedEvent;
import com.neo.logging.CorrelationId;
import com.neo.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxRelayTest {

  /** A clock the test moves forward by hand. */
  static final class TestClock extends Clock {
    Instant now = Instant.parse("2026-01-01T00:00:00Z");

    void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
  private final KafkaPublisher kafka = mock(KafkaPublisher.class);
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final TestClock clock = new TestClock();
  private final List<String> sentWithCorrelationId = new ArrayList<>();
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger relayLogger = (Logger) LoggerFactory.getLogger(OutboxRelay.class);
  private Level previousLevel;

  // warn-after-attempts 3; pause 2s doubling to 8s
  private OutboxRelay relay(boolean enabled) {
    DwellKafkaProperties kafkaProps = new DwellKafkaProperties();
    kafkaProps.setTrustedPackages(List.of("com.neo.event"));
    return new OutboxRelay(
        repository,
        new OutboxProperties(enabled, 1000, 50, 1000, 3_600_000, 7, 3, 2000, 8000),
        kafka,
        objectMapper,
        kafkaProps,
        new TransactionTemplate(mock(PlatformTransactionManager.class)),
        clock);
  }

  private OutboxEvent row(String type, Object payload, String correlationId) throws Exception {
    OutboxEvent row = new OutboxEvent();
    row.setId(UUID.randomUUID());
    row.setTopic("product-image-uploaded");
    row.setMessageKey("key-" + correlationId);
    row.setType(type);
    row.setPayload(objectMapper.writeValueAsString(payload));
    row.setCorrelationId(correlationId);
    return row;
  }

  private OutboxEvent row(String correlationId) throws Exception {
    return row(ProductImageUploadedEvent.class.getName(), event(), correlationId);
  }

  private ProductImageUploadedEvent event() {
    return new ProductImageUploadedEvent(UUID.randomUUID(), UUID.randomUUID(), "a.png");
  }

  private void kafkaFails(String key, Exception cause) throws Exception {
    doThrow(new ExecutionException(cause)).when(kafka).sendAndWait(anyString(), eq(key), any());
  }

  private void kafkaUnreachable() throws Exception {
    doThrow(new ExecutionException(new TimeoutException("Topic not present in metadata")))
        .when(kafka)
        .sendAndWait(anyString(), anyString(), any());
  }

  @BeforeEach
  void setUp() throws Exception {
    doAnswer(
            inv -> {
              sentWithCorrelationId.add(MDC.get(CorrelationId.MDC_KEY));
              return null;
            })
        .when(kafka)
        .sendAndWait(anyString(), anyString(), any());
    logs.start();
    relayLogger.addAppender(logs);
    previousLevel = relayLogger.getLevel();
    relayLogger.setLevel(Level.DEBUG);
  }

  @AfterEach
  void tearDown() {
    relayLogger.detachAppender(logs);
    relayLogger.setLevel(previousLevel);
  }

  private List<String> logged(Level level) {
    return logs.list.stream()
        .filter(e -> e.getLevel() == level)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  @Test
  void sendsRowsInOrderWithTheirCorrelationIdAndMarksThemSent() throws Exception {
    ProductImageUploadedEvent first = event();
    OutboxEvent a = row(ProductImageUploadedEvent.class.getName(), first, "req-1");
    OutboxEvent b = row("req-2");
    when(repository.lockUnsent(50)).thenReturn(List.of(a, b));

    relay(true).sendBatch();

    var order = org.mockito.Mockito.inOrder(kafka);
    order.verify(kafka).sendAndWait("product-image-uploaded", "key-req-1", first);
    order.verify(kafka).sendAndWait(anyString(), eq("key-req-2"), any());
    assertThat(sentWithCorrelationId).containsExactly("req-1", "req-2");
    assertThat(a.getSentAt()).isEqualTo(clock.now);
    assertThat(b.getSentAt()).isEqualTo(clock.now);
  }

  @Test
  void kafkaUnreachableRecordsTheFailureAndStopsTheBatch() throws Exception {
    OutboxEvent a = row("req-1");
    OutboxEvent b = row("req-2");
    when(repository.lockUnsent(50)).thenReturn(List.of(a, b));
    kafkaFails("key-req-1", new TimeoutException("broker down"));

    relay(true).sendBatch();

    assertThat(a.getSentAt()).isNull();
    assertThat(a.getFailedAt()).isNull();
    assertThat(a.getAttempts()).isEqualTo(1);
    assertThat(a.getLastError()).isEqualTo("TimeoutException: broker down");
    verify(kafka, never()).sendAndWait(anyString(), eq("key-req-2"), any());
    assertThat(b.getSentAt()).isNull();
  }

  @Test
  void aRowThatCanNeverBeSentIsParkedAndTheNextOneStillGoesOut() throws Exception {
    OutboxEvent untrusted = row("java.lang.Runtime", event(), "req-1");
    OutboxEvent unreadable = row("req-2");
    unreadable.setPayload("{not json");
    OutboxEvent tooLarge = row("req-3");
    OutboxEvent good = row("req-4");
    when(repository.lockUnsent(50)).thenReturn(List.of(untrusted, unreadable, tooLarge, good));
    kafkaFails("key-req-3", new RecordTooLargeException("too large"));
    OutboxRelay relay = relay(true);

    relay.sendBatch();

    assertThat(List.of(untrusted, unreadable, tooLarge))
        .allSatisfy(
            r -> {
              assertThat(r.getFailedAt()).isEqualTo(clock.now);
              assertThat(r.getSentAt()).isNull();
            });
    assertThat(untrusted.getLastError()).contains("not in app.kafka.trusted-packages");
    assertThat(tooLarge.getLastError()).isEqualTo("RecordTooLargeException: too large");
    assertThat(good.getSentAt()).isEqualTo(clock.now);
    assertThat(relay.isPaused()).isFalse();
    assertThat(logged(Level.ERROR)).hasSize(3).allMatch(m -> m.contains("parked"));
  }

  @Test
  void whileKafkaIsUnreachableTheRelayPausesWithoutTouchingTheDatabase() throws Exception {
    when(repository.lockUnsent(50)).thenReturn(List.of(row("req-1")));
    kafkaUnreachable();
    OutboxRelay relay = relay(true);

    relay.sendBatch(); // fails: pause 2s (+ up to 20% jitter)
    relay.sendBatch(); // still paused
    clock.advance(Duration.ofMillis(1500));
    relay.sendBatch(); // still paused

    verify(repository, times(1)).lockUnsent(anyInt());
    assertThat(relay.isPaused()).isTrue();

    clock.advance(Duration.ofMillis(1000)); // past 2s + 20%
    relay.sendBatch();

    verify(repository, times(2)).lockUnsent(anyInt());
  }

  @Test
  void thePauseDoublesUpToTheMaximum() throws Exception {
    when(repository.lockUnsent(50)).thenReturn(List.of(row("req-1")));
    kafkaUnreachable();
    OutboxRelay relay = relay(true);
    List<Long> pausesMs = new ArrayList<>();

    for (int i = 0; i < 5; i++) {
      relay.sendBatch();
      Instant start = clock.now;
      while (relay.isPaused()) {
        clock.advance(Duration.ofMillis(100));
      }
      pausesMs.add(Duration.between(start, clock.now).toMillis());
    }

    // 2s, 4s, 8s, 8s, 8s, each plus up to 20% jitter (rounded up to the 100 ms test step)
    long[] base = {2000, 4000, 8000, 8000, 8000};
    for (int i = 0; i < base.length; i++) {
      assertThat(pausesMs.get(i)).isBetween(base[i], base[i] + base[i] / 5 + 100);
    }
  }

  @Test
  void aLongOutageLogsOnePauseWarningAndTheRecoveryWithTheRowsCorrelationId() throws Exception {
    OutboxEvent a = row("req-1");
    when(repository.lockUnsent(50)).thenReturn(List.of(a));
    kafkaUnreachable();
    OutboxRelay relay = relay(true);

    for (int i = 0; i < 6; i++) {
      relay.sendBatch();
      clock.advance(Duration.ofSeconds(10)); // past any pause
    }
    doNothing().when(kafka).sendAndWait(anyString(), anyString(), any());
    relay.sendBatch();

    assertThat(a.getSentAt()).isNotNull();
    assertThat(logged(Level.WARN))
        .containsExactly(
            "Kafka unreachable: outbox paused, next try in 2000 ms",
            "Outbox event "
                + a.getId()
                + " to product-image-uploaded failed 3 times, still"
                + " retrying: TimeoutException: Topic not present in metadata");
    assertThat(logged(Level.INFO))
        .containsExactly(
            "Outbox event "
                + a.getId()
                + " to product-image-uploaded not sent yet, will retry:"
                + " TimeoutException: Topic not present in metadata",
            "Outbox event " + a.getId() + " to product-image-uploaded sent after 6 failed attempts",
            "Kafka reachable again: outbox resumed");
    assertThat(logs.list)
        .filteredOn(e -> e.getFormattedMessage().startsWith("Outbox event"))
        .allSatisfy(e -> assertThat(e.getMDCPropertyMap()).containsEntry("correlationId", "req-1"));
    assertThat(relay.isPaused()).isFalse();
  }

  @Test
  void cleanupDeletesRowsSentBeforeTheKeepPeriod() {
    when(repository.deleteSentBefore(any())).thenReturn(3);

    relay(true).deleteOldSent();

    var cutoff = ArgumentCaptor.forClass(Instant.class);
    verify(repository).deleteSentBefore(cutoff.capture());
    assertThat(cutoff.getValue()).isEqualTo(clock.now.minus(Duration.ofDays(7)));
  }

  @Test
  void switchedOffItDoesNothing() {
    relay(false).sendBatch();
    relay(false).deleteOldSent();

    verify(repository, never()).lockUnsent(anyInt());
    verify(repository, never()).deleteSentBefore(any());
    verifyNoInteractions(kafka);
  }
}
