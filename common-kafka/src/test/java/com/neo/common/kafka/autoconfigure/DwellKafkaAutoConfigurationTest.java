package com.neo.common.kafka.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.neo.common.kafka.CorrelationIdProducerInterceptor;
import com.neo.common.kafka.CorrelationIdRecordInterceptor;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationSupport;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

/**
 * Runs with Spring Boot's own Kafka auto-configuration, as in a service. No broker: KafkaAdmin
 * doesn't connect (auto-create off) and nothing is sent.
 */
class DwellKafkaAutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  DwellKafkaAutoConfiguration.class,
                  DwellKafkaRetryAutoConfiguration.class,
                  KafkaAutoConfiguration.class))
          .withPropertyValues(
              "spring.kafka.admin.auto-create=false",
              "spring.kafka.listener.concurrency=2",
              "app.kafka.trusted-packages=com.example.events,com.example.more",
              "app.kafka.default-partitions=4",
              "app.kafka.topics.orders.name=orders",
              "app.kafka.topics.alerts.name=alerts",
              "app.kafka.topics.alerts.partitions=1",
              "app.kafka.topics.alerts.dlt=true");

  @Test
  void producersSendJsonWithTypeHeadersAndTheCorrelationId() {
    runner.run(
        ctx ->
            assertThat(ctx.getBean(ProducerFactory.class).getConfigurationProperties())
                .containsEntry(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class)
                .containsEntry(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class)
                .containsEntry(JsonSerializer.ADD_TYPE_INFO_HEADERS, true)
                .containsEntry(
                    ProducerConfig.INTERCEPTOR_CLASSES_CONFIG,
                    CorrelationIdProducerInterceptor.class.getName()));
  }

  @Test
  void consumersOnlyTrustTheConfiguredPackagesAndNeverAutoCommit() {
    runner.run(
        ctx ->
            assertThat(ctx.getBean(ConsumerFactory.class).getConfigurationProperties())
                .containsEntry(
                    ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class)
                .containsEntry(
                    ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ErrorHandlingDeserializer.class)
                .containsEntry(
                    ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS, JsonDeserializer.class)
                .containsEntry(
                    JsonDeserializer.TRUSTED_PACKAGES, "com.example.events,com.example.more")
                .containsEntry(JsonDeserializer.USE_TYPE_INFO_HEADERS, true)
                .containsEntry(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false));
  }

  @Test
  void listenersUseManualAcksAndStillGetBootsListenerSettings() {
    runner.run(
        ctx -> {
          ConcurrentKafkaListenerContainerFactory<?, ?> factory =
              ctx.getBean(
                  "kafkaListenerContainerFactory", ConcurrentKafkaListenerContainerFactory.class);
          assertThat(factory.getContainerProperties().getAckMode())
              .isEqualTo(AckMode.MANUAL_IMMEDIATE);
          // spring.kafka.listener.concurrency came through Boot's configurer
          assertThat(factory).extracting("concurrency").isEqualTo(2);
          assertThat(ctx).hasSingleBean(CorrelationIdRecordInterceptor.class);
          assertThat(ctx.getBean(RetryTopicConfigurationSupport.class))
              .isInstanceOf(DwellKafkaRetryAutoConfiguration.class);
        });
  }

  @Test
  void topicsAreDeclaredWithTheirOwnOrTheDefaultSizes() {
    runner.run(
        ctx -> {
          // NewTopics' getter isn't public: read its field
          assertThat(ctx.getBean(KafkaAdmin.NewTopics.class))
              .extracting(
                  "newTopics", org.assertj.core.api.InstanceOfAssertFactories.list(NewTopic.class))
              .extracting(NewTopic::name, NewTopic::numPartitions)
              .containsExactly(
                  org.assertj.core.groups.Tuple.tuple("orders", 4),
                  org.assertj.core.groups.Tuple.tuple("alerts", 1),
                  org.assertj.core.groups.Tuple.tuple("alerts.DLT", 1));
        });
  }

  @Test
  void aTopicWithoutANameStopsStartupWithAClearMessage() {
    runner
        .withPropertyValues("app.kafka.topics.broken.partitions=2")
        .run(
            ctx ->
                assertThat(ctx)
                    .getFailure()
                    .rootCause()
                    .hasMessage("app.kafka.topics.broken.name must be set"));
  }

  @Test
  void aRetryPolicyThatCantWorkStopsStartupWithEveryProblem() {
    runner
        .withPropertyValues(
            "app.kafka.retry.attempts=0",
            "app.kafka.retry.delay-ms=60000",
            "app.kafka.retry.max-delay-ms=1000")
        .run(
            ctx ->
                assertThat(ctx)
                    .getFailure()
                    .rootCause()
                    .hasMessage(
                        "app.kafka.retry: attempts must be at least 1;"
                            + " max-delay-ms must not be below delay-ms"));
  }

  @Test
  void aServiceCanReplaceEachPiece() {
    runner
        .withUserConfiguration(OwnBeans.class)
        .run(
            ctx -> {
              assertThat(ctx.getBean("kafkaListenerContainerFactory"))
                  .isSameAs(ctx.getBean(OwnBeans.class).factory);
              assertThat(ctx.getBean(RecordInterceptor.class)).isSameAs(OwnBeans.INTERCEPTOR);
              assertThat(ctx).doesNotHaveBean(CorrelationIdRecordInterceptor.class);
            });
  }

  @Configuration
  static class OwnBeans {
    static final RecordInterceptor<Object, Object> INTERCEPTOR = (record, consumer) -> record;
    final ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new ConcurrentKafkaListenerContainerFactory<>();

    @Bean
    ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory() {
      return factory;
    }

    @Bean
    RecordInterceptor<Object, Object> ownInterceptor() {
      return INTERCEPTOR;
    }
  }
}
