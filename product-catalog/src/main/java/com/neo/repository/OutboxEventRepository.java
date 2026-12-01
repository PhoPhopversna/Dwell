package com.neo.repository;

import com.neo.entity.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

  // SKIP LOCKED: two instances never take the same rows; call it inside a transaction
  @Query(
      value =
          "SELECT * FROM outbox_events WHERE sent_at IS NULL AND failed_at IS NULL"
              + " ORDER BY created_at, id"
              + " LIMIT :batch FOR UPDATE SKIP LOCKED",
      nativeQuery = true)
  List<OutboxEvent> lockUnsent(@Param("batch") int batch);

  @Modifying
  @Query("DELETE FROM OutboxEvent e WHERE e.sentAt < :before")
  int deleteSentBefore(@Param("before") Instant before);
}
