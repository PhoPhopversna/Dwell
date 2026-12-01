package com.neo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo.entity.OutboxEvent;
import com.neo.logging.CorrelationId;
import com.neo.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Saves an event as an outbox row in the caller's transaction; OutboxRelay sends it. */
@Service
public class OutboxPublisher {

  private final OutboxEventRepository outboxEventRepository;
  private final ObjectMapper objectMapper;

  public OutboxPublisher(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
    this.outboxEventRepository = outboxEventRepository;
    this.objectMapper = objectMapper;
  }

  // MANDATORY: fails outside a transaction, so the event can't be saved without the change
  @Transactional(propagation = Propagation.MANDATORY)
  public void publish(String topic, String key, Object event) {
    OutboxEvent row = new OutboxEvent();
    row.setTopic(topic);
    row.setMessageKey(key);
    row.setType(event.getClass().getName());
    row.setPayload(objectMapper.valueToTree(event).toString());
    row.setCorrelationId(CorrelationId.current());
    outboxEventRepository.save(row);
  }
}
