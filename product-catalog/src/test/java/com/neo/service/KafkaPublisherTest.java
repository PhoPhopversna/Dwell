package com.neo.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.neo.config.OutboxProperties;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;

class KafkaPublisherTest {

  @Test
  void keepsBootsProducerSettingsWithTimeoutsThatEndBeforeTheRelayRetries() {
    var boot =
        new DefaultKafkaProducerFactory<>(
            Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092",
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class,
                ProducerConfig.INTERCEPTOR_CLASSES_CONFIG, "com.example.Interceptor"));
    var outbox = new OutboxProperties(true, 1000, 50, 4000, 3_600_000, 7, 10, 2000, 60000);

    KafkaPublisher publisher = new KafkaPublisher(boot, outbox);

    assertThat(publisher.producerConfigs())
        .containsEntry(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092")
        .containsEntry(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class)
        .containsEntry(ProducerConfig.INTERCEPTOR_CLASSES_CONFIG, "com.example.Interceptor")
        .containsEntry(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 4000)
        .containsEntry(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 2000)
        .containsEntry(ProducerConfig.MAX_BLOCK_MS_CONFIG, 2000L);
    publisher.close();
  }
}
