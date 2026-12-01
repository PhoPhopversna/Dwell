package com.neo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** An event saved with the business change; OutboxRelay sends it to Kafka. */
@Entity
@Table(name = "outbox_events")
@Getter
@Setter
public class OutboxEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(nullable = false)
  private String topic;

  @Column(name = "message_key")
  private String messageKey;

  @Column(nullable = false)
  private String type;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(columnDefinition = "jsonb", nullable = false)
  private String payload;

  // Null for events not started by a request (e.g. a scheduled job)
  @Column(name = "correlation_id")
  private String correlationId;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  // Null until the relay has Kafka's ack
  @Column(name = "sent_at")
  private Instant sentAt;

  // Set when the row can never be sent (bad payload, record too large...); the relay skips it
  @Column(name = "failed_at")
  private Instant failedAt;

  @Column(nullable = false)
  private int attempts;

  @Column(name = "last_error", columnDefinition = "text")
  private String lastError;
}
