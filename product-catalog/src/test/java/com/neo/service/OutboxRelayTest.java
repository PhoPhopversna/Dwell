package com.neo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.config.OutboxProperties;
import com.neo.entity.OutboxEvent;
import com.neo.event.ProductImageUploadedEvents;
import com.neo.logging.CorrelationId;
import com.neo.repository.OutboxEventRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class OutboxRelayTest {

  private final OutboxEventRepository repository = mock(OutboxEventRepository.class);

  private final KafkaPublisher kafka = mock(KafkaPublisher.class);

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final List<String> sentWithCorrelationId = new ArrayList<>();

  private OutboxRelay relay(boolean enabled) {
    DwellKafkaProperties kafkaProps = new DwellKafkaProperties();
    kafkaProps.setTrustedPackages(List.of("com.neo.event"));
    return new OutboxRelay(
        repository,
        new OutboxProperties(enabled, 1000, 50, 1000, 3_600_000, 7, 3),
        kafka,
        objectMapper,
        kafkaProps);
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

  private ProductImageUploadedEvents event() {
    return new ProductImageUploadedEvents(UUID.randomUUID(), UUID.randomUUID(), "a.png");
  }

  @BeforeEach
  void kafkaAccepts() throws Exception {
    org.mockito.Mockito.doAnswer(
            inv -> {
              sentWithCorrelationId.add(MDC.get(CorrelationId.MDC_KEY));
              return null;
            })
        .when(kafka)
        .sendAndWait(anyString(), anyString(), any());
  }

  @Test
  void sendsRowsInOrderWithTheirCorrelationIdAndMarksThemSent() throws Exception {
    ProductImageUploadedEvents first = event();
    OutboxEvent a = row(ProductImageUploadedEvents.class.getName(), first, "req-1");
    OutboxEvent b = row(ProductImageUploadedEvents.class.getName(), event(), "req-2");
    when(repository.lockUnsent(50)).thenReturn(List.of(a, b));

    relay(true).sendBatch();

    var order = org.mockito.Mockito.inOrder(kafka);
    order.verify(kafka).sendAndWait("product-image-uploaded", "key-req-1", first);
    order
        .verify(kafka)
        .sendAndWait(anyString(), org.mockito.ArgumentMatchers.eq("key-req-2"), any());
    assertThat(sentWithCorrelationId).containsExactly("req-1", "req-2");
    assertThat(a.getSentAt()).isNotNull();
    assertThat(b.getSentAt()).isNotNull();
  }

  @Test
  void aFailedSendIsRecordedAndStopsTheBatch() throws Exception {
    OutboxEvent a = row(ProductImageUploadedEvents.class.getName(), event(), "req-1");
    OutboxEvent b = row(ProductImageUploadedEvents.class.getName(), event(), "req-2");
    when(repository.lockUnsent(50)).thenReturn(List.of(a, b));
    org.mockito.Mockito.doThrow(
            new java.util.concurrent.ExecutionException(new IllegalStateException("broker down")))
        .when(kafka)
        .sendAndWait(anyString(), org.mockito.ArgumentMatchers.eq("key-req-1"), any());

    relay(true).sendBatch();

    assertThat(a.getSentAt()).isNull();
    assertThat(a.getAttempts()).isEqualTo(1);
    assertThat(a.getLastError()).isEqualTo("IllegalStateException: broker down");
    verify(kafka, never())
        .sendAndWait(anyString(), org.mockito.ArgumentMatchers.eq("key-req-2"), any());
    assertThat(b.getSentAt()).isNull();
  }

  @Test
  void aTypeOutsideTheTrustedPackagesIsNeverLoaded() throws Exception {
    OutboxEvent a = row("java.lang.Runtime", event(), "req-1");
    when(repository.lockUnsent(50)).thenReturn(List.of(a));

    relay(true).sendBatch();

    verifyNoInteractions(kafka);
    assertThat(a.getSentAt()).isNull();
    assertThat(a.getLastError()).contains("not in app.kafka.trusted-packages");
  }

  @Test
  void aLongOutageLogsOneInfoAndOneWarnThenTheRecoveryAllWithTheRowsCorrelationId()
      throws Exception {
    ch.qos.logback.classic.Logger logger =
        (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(OutboxRelay.class);
    var appender =
        new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    ch.qos.logback.classic.Level previousLevel = logger.getLevel();
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      OutboxEvent a = row(ProductImageUploadedEvents.class.getName(), event(), "req-1");
      when(repository.lockUnsent(50)).thenReturn(List.of(a));
      org.mockito.Mockito.doThrow(
              new java.util.concurrent.ExecutionException(new IllegalStateException("broker down")))
          .when(kafka)
          .sendAndWait(anyString(), anyString(), any());
      OutboxRelay relay = relay(true); // warn-after-attempts = 3

      for (int i = 0; i < 12; i++) {
        relay.sendBatch();
      }
      org.mockito.Mockito.doNothing().when(kafka).sendAndWait(anyString(), anyString(), any());
      relay.sendBatch();

      var events = appender.list;
      assertThat(events).hasSize(13);
      assertThat(events)
          .allSatisfy(
              e -> assertThat(e.getMDCPropertyMap()).containsEntry("correlationId", "req-1"));
      assertThat(events)
          .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
          .singleElement()
          .satisfies(e -> assertThat(e.getFormattedMessage()).contains("failed 3 times"));
      assertThat(events)
          .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.INFO)
          .extracting(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
          .satisfiesExactly(
              first -> assertThat(first).contains("not sent yet, will retry"),
              last -> assertThat(last).contains("sent after 12 failed attempts"));
      assertThat(a.getSentAt()).isNotNull();
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previousLevel);
    }
  }

  @Test
  void cleanupDeletesRowsSentBeforeTheKeepPeriod() {
    when(repository.deleteSentBefore(any())).thenReturn(3);
    java.time.Instant before = java.time.Instant.now().minus(java.time.Duration.ofDays(7));

    relay(true).deleteOldSent();

    var cutoff = org.mockito.ArgumentCaptor.forClass(java.time.Instant.class);
    verify(repository).deleteSentBefore(cutoff.capture());
    assertThat(cutoff.getValue()).isBetween(before.minusSeconds(5), before.plusSeconds(5));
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
