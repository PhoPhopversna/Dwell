package com.neo.common.kafka.autoconfigure;

import com.neo.common.kafka.CorrelationIdProducerInterceptor;
import com.neo.common.kafka.CorrelationIdRecordInterceptor;
import com.neo.common.kafka.DwellKafkaProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.kafka.DefaultKafkaConsumerFactoryCustomizer;
import org.springframework.boot.autoconfigure.kafka.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;


@AutoConfiguration(before = KafkaAutoConfiguration.class)
@ConditionalOnClass(KafkaTemplate.class)
@EnableConfigurationProperties(DwellKafkaProperties.class)
public class DwellKafkaAutoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(DwellKafkaAutoConfiguration.class);

  DwellKafkaAutoConfiguration(DwellKafkaProperties props) {
    checkRetry(props.getRetry());
  }

  /** Fails startup on a retry policy that can't work, instead of failing on the first error. */
  static void checkRetry(DwellKafkaProperties.Retry retry) {
    List<String> problems = new ArrayList<>();
    if (retry.getAttempts() < 1) {
      problems.add("attempts must be at least 1");
    }
    if (retry.getDelayMs() < 1) {
      problems.add("delay-ms must be positive");
    }
    if (retry.getMultiplier() < 1) {
      problems.add("multiplier must be at least 1");
    }
    if (retry.getMaxDelayMs() < retry.getDelayMs()) {
      problems.add("max-delay-ms must not be below delay-ms");
    }
    if (!problems.isEmpty()) {
      throw new IllegalStateException("app.kafka.retry: " + String.join("; ", problems));
    }
  }

  @Bean
  DefaultKafkaProducerFactoryCustomizer dwellKafkaProducerSettings() {
    return factory ->
        factory.updateConfigs(
            Map.of(
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                JsonSerializer.class,
                // Consumers pick the event class from this header
                JsonSerializer.ADD_TYPE_INFO_HEADERS,
                true,
                ProducerConfig.INTERCEPTOR_CLASSES_CONFIG,
                CorrelationIdProducerInterceptor.class.getName()));
  }

  @Bean
  DefaultKafkaConsumerFactoryCustomizer dwellKafkaConsumerSettings(DwellKafkaProperties props) {
    if (props.getTrustedPackages().isEmpty()) {
      log.warn(
          "app.kafka.trusted-packages is empty: consumers can't deserialize any event class"
              + " (records will go to the DLT)");
    }
    String trusted = String.join(",", props.getTrustedPackages());
    return factory ->
        factory.updateConfigs(
            Map.of(
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                ErrorHandlingDeserializer.class,
                ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS,
                JsonDeserializer.class,
                JsonDeserializer.TRUSTED_PACKAGES,
                trusted,
                JsonDeserializer.USE_TYPE_INFO_HEADERS,
                true,
                // Offsets are committed by the listeners' ack.acknowledge()
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false));
  }

  /** Spring Boot applies a RecordInterceptor bean to its listener containers. */
  @Bean
  @ConditionalOnMissingBean(RecordInterceptor.class)
  CorrelationIdRecordInterceptor correlationIdRecordInterceptor() {
    return new CorrelationIdRecordInterceptor();
  }

  /**
   * Boot's listener container factory (same name, so Boot doesn't create its own) plus manual acks.
   * Everything from {@code spring.kafka.listener} still applies through the configurer.
   */
  @Bean
  @ConditionalOnMissingBean(name = "kafkaListenerContainerFactory")
  ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
      ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
      ConsumerFactory<Object, Object> consumerFactory) {
    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    configurer.configure(factory, consumerFactory);
    factory.getContainerProperties().setAckMode(AckMode.MANUAL_IMMEDIATE);
    return factory;
  }

  /** The topics of {@code app.kafka.topics}; KafkaAdmin creates the missing ones at startup. */
  @Bean
  KafkaAdmin.NewTopics dwellKafkaTopics(DwellKafkaProperties props) {
    List<NewTopic> topics = new ArrayList<>();
    props
        .getTopics()
        .forEach(
            (key, topic) -> {
              if (topic.getName() == null || topic.getName().isBlank()) {
                throw new IllegalStateException("app.kafka.topics." + key + ".name must be set");
              }
              int partitions =
                  topic.getPartitions() != null
                      ? topic.getPartitions()
                      : props.getDefaultPartitions();
              short replicas =
                  topic.getReplicas() != null ? topic.getReplicas() : props.getDefaultReplicas();
              topics.add(
                  TopicBuilder.name(topic.getName())
                      .partitions(partitions)
                      .replicas(replicas)
                      .build());
              if (topic.isDlt()) {
                topics.add(
                    TopicBuilder.name(topic.getName() + ".DLT")
                        .partitions(1)
                        .replicas(replicas)
                        .build());
              }
            });
    return new KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
  }
}
