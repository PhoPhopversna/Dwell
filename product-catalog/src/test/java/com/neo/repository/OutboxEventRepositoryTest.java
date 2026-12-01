package com.neo.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.neo.entity.OutboxEvent;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

class OutboxEventRepositoryTest extends AbstractRepositoryTest {

  @Autowired private OutboxEventRepository repository;
  @Autowired private TestEntityManager em;

  private OutboxEvent saved(String key, Instant sentAt) throws InterruptedException {
    return saved(key, sentAt, null);
  }

  private OutboxEvent saved(String key, Instant sentAt, Instant failedAt)
      throws InterruptedException {
    OutboxEvent row = new OutboxEvent();
    row.setTopic("product-image-uploaded");
    row.setMessageKey(key);
    row.setType("com.neo.event.ProductImageUploadedEvent");
    row.setPayload("{\"objectName\":\"" + key + ".png\"}");
    row.setSentAt(sentAt);
    row.setFailedAt(failedAt);
    em.persist(row);
    em.flush();
    Thread.sleep(5); // distinct created_at, so the order is defined
    return row;
  }

  @Test
  void lockUnsentReturnsOnlyUnsentRowsOldestFirstUpToTheBatchSize() throws Exception {
    saved("a", null);
    saved("sent", Instant.now());
    saved("parked", null, Instant.now());
    saved("b", null);
    saved("c", null);
    em.clear();

    List<OutboxEvent> rows = repository.lockUnsent(2);

    assertThat(rows).extracting(OutboxEvent::getMessageKey).containsExactly("a", "b");
    assertThat(rows.get(0).getCreatedAt()).isNotNull();
    assertThat(rows.get(0).getAttempts()).isZero();
  }

  @Test
  void theJsonbPayloadRoundTrips() throws Exception {
    OutboxEvent row = saved("a", null);
    em.clear();

    assertThat(repository.findById(row.getId()).orElseThrow().getPayload())
        .contains("\"objectName\"")
        .contains("a.png");
  }

  @Test
  void deleteSentBeforeOnlyRemovesOldSentRows() throws Exception {
    Instant now = Instant.now();
    saved("old", now.minus(10, ChronoUnit.DAYS));
    saved("recent", now.minus(1, ChronoUnit.DAYS));
    saved("unsent", null);

    int deleted = repository.deleteSentBefore(now.minus(7, ChronoUnit.DAYS));
    em.clear();

    assertThat(deleted).isEqualTo(1);
    assertThat(repository.findAll())
        .extracting(OutboxEvent::getMessageKey)
        .containsExactlyInAnyOrder("recent", "unsent");
  }
}
