package com.neo.common.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;

/**
 * Spring Kafka finds {@code @RetryableTopic} through merged annotations, so a listener with only
 * {@code @DwellRetryableTopic} gets the whole policy, and the annotation's fallbacks match the
 * defaults in {@link DwellKafkaProperties.Retry}.
 */
class DwellRetryableTopicTest {

  @DwellRetryableTopic
  void listener() {}

  @Test
  void aListenerWithTheDwellAnnotationGetsTheWholeRetryPolicy() throws Exception {
    Method method = DwellRetryableTopicTest.class.getDeclaredMethod("listener");

    RetryableTopic retry = AnnotatedElementUtils.findMergedAnnotation(method, RetryableTopic.class);

    assertThat(retry).isNotNull();
    assertThat(retry.attempts()).isEqualTo("${app.kafka.retry.attempts:4}");
    assertThat(retry.backoff().delayExpression()).isEqualTo("${app.kafka.retry.delay-ms:60000}");
    assertThat(retry.backoff().multiplierExpression()).isEqualTo("${app.kafka.retry.multiplier:5}");
    assertThat(retry.backoff().maxDelayExpression())
        .isEqualTo("${app.kafka.retry.max-delay-ms:1800000}");
    assertThat(retry.retryTopicSuffix()).isEqualTo("-retry");
    assertThat(retry.dltTopicSuffix()).isEqualTo(".DLT");
    assertThat(retry.topicSuffixingStrategy())
        .isEqualTo(TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE);
    assertThat(retry.dltStrategy()).isEqualTo(DltStrategy.FAIL_ON_ERROR);
    assertThat(retry.numPartitions()).isEqualTo("${app.kafka.default-partitions:3}");
    assertThat(retry.replicationFactor()).isEqualTo("${app.kafka.default-replicas:1}");
  }

  @Test
  void theAnnotationsFallbacksAreThePropertyDefaults() {
    DwellKafkaProperties props = new DwellKafkaProperties();
    DwellKafkaProperties.Retry retry = props.getRetry();

    assertThat(retry.getAttempts()).isEqualTo(4);
    assertThat(retry.getDelayMs()).isEqualTo(60_000);
    assertThat(retry.getMultiplier()).isEqualTo(5);
    assertThat(retry.getMaxDelayMs()).isEqualTo(1_800_000);
    assertThat(props.getDefaultPartitions()).isEqualTo(3);
    assertThat(props.getDefaultReplicas()).isEqualTo((short) 1);
  }
}
