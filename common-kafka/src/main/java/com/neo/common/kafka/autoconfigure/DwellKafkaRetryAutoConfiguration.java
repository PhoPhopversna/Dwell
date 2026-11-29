package com.neo.common.kafka.autoconfigure;

import java.util.function.Consumer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.retrytopic.DeadLetterPublishingRecovererFactory;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationSupport;
import org.springframework.kafka.retrytopic.RetryTopicSchedulerWrapper;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@AutoConfiguration
@ConditionalOnClass(KafkaTemplate.class)
// "ignored": the condition would otherwise see this class itself (it is a
// RetryTopicConfigurationSupport)
@ConditionalOnMissingBean(
    value = RetryTopicConfigurationSupport.class,
    ignored = DwellKafkaRetryAutoConfiguration.class)
public class DwellKafkaRetryAutoConfiguration extends RetryTopicConfigurationSupport {

  private final KafkaTemplate<String, byte[]> bytesTemplate;

  DwellKafkaRetryAutoConfiguration(ProducerFactory<?, ?> producerFactory) {
    // Records that failed deserialization only have their raw bytes: forward them as-is
    this.bytesTemplate =
        new KafkaTemplate<>(
            new DefaultKafkaProducerFactory<>(
                producerFactory.getConfigurationProperties(),
                new StringSerializer(),
                new ByteArraySerializer()));
  }

  @Override
  protected Consumer<DeadLetterPublishingRecovererFactory>
      configureDeadLetterPublishingContainerFactory() {
    return factory ->
        factory.setDeadLetterPublisherCreator(
            (templateResolver, destinationResolver) ->
                new DeadLetterPublishingRecoverer(
                    record ->
                        record.value() instanceof byte[]
                            ? bytesTemplate
                            : templateResolver.apply(record),
                    destinationResolver));
  }

  @Override
  protected void configureCustomizers(CustomizersConfigurer customizers) {
    // Manual acks: commit the forwarded record, or it is forwarded again after a restart
    customizers.customizeErrorHandler(handler -> handler.setCommitRecovered(true));
  }

  @Bean
  RetryTopicSchedulerWrapper retryTopicSchedulerWrapper() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("kafka-retry-");
    scheduler.initialize();
    return new RetryTopicSchedulerWrapper(scheduler);
  }
}
