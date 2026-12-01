package com.neo.service;

import com.neo.config.OutboxProperties;
import jakarta.annotation.PreDestroy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.stereotype.Service;

/** The outbox relay's sender: waits for Kafka's ack, and a timed-out record is never sent later. */
@Service
public class KafkaPublisher {

  private final DefaultKafkaProducerFactory<String, Object> producerFactory;
  private final KafkaTemplate<String, Object> kafkaTemplate;
  private final long waitMs;

  public KafkaPublisher(ProducerFactory<?, ?> bootProducerFactory, OutboxProperties outbox) {
    // Boot's settings (serializers, correlation-id interceptor), with the outbox's timeouts: the
    // producer gives up on a record by the time the relay does, so a retry can't add a copy
    Map<String, Object> configs = new HashMap<>(bootProducerFactory.getConfigurationProperties());
    configs.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) outbox.sendTimeoutMs());
    configs.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) (outbox.sendTimeoutMs() / 2));
    configs.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, outbox.sendTimeoutMs() / 2);
    this.producerFactory = new DefaultKafkaProducerFactory<>(configs);
    this.kafkaTemplate = new KafkaTemplate<>(producerFactory);
    // The relay logs failures itself; the default listener logs ERROR with the payload per retry
    this.kafkaTemplate.setProducerListener(new ProducerListener<>() {});
    // send() may block up to max.block.ms, then the producer fails the record at
    // delivery.timeout.ms
    this.waitMs = outbox.sendTimeoutMs() / 2 + outbox.sendTimeoutMs() + 1000;
  }

  /** Sends and waits for Kafka's ack; throws when the record wasn't stored. */
  public void sendAndWait(String topic, String key, Object event) throws Exception {
    kafkaTemplate.send(topic, key, event).get(waitMs, TimeUnit.MILLISECONDS);
  }

  Map<String, Object> producerConfigs() {
    return producerFactory.getConfigurationProperties();
  }

  @PreDestroy
  void close() {
    producerFactory.destroy();
  }
}
