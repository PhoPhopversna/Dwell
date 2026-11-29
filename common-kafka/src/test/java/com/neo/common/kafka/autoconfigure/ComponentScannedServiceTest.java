package com.neo.common.kafka.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationSupport;

/**
 * Dwell's services have their application class in {@code com.neo}, so their component scan also
 * covers this module's packages. Spring Boot keeps listed auto-configurations out of that scan;
 * anything else would be registered twice or back off from itself. This happened once: the retry
 * setup was a nested class, the scan picked it up, and Spring Kafka's default retry setup ran
 * instead (dead letters re-encoded as JSON, forwarded records not committed).
 */
class ComponentScannedServiceTest {

  /** What {@code @SpringBootApplication} in package com.neo does. */
  @Configuration
  @ComponentScan(
      basePackages = "com.neo.common.kafka",
      excludeFilters = {
        @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
        @ComponentScan.Filter(
            type = FilterType.CUSTOM,
            classes = AutoConfigurationExcludeFilter.class)
      })
  static class ServiceInComNeo {}

  @Test
  void aServiceScanningComNeoGetsExactlyDwellsRetrySetup() {
    new ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DwellKafkaAutoConfiguration.class,
                DwellKafkaRetryAutoConfiguration.class,
                KafkaAutoConfiguration.class))
        .withUserConfiguration(ServiceInComNeo.class)
        .withPropertyValues(
            "spring.kafka.admin.auto-create=false", "app.kafka.trusted-packages=com.example")
        .run(
            ctx -> {
              assertThat(ctx).hasNotFailed();
              Map<String, RetryTopicConfigurationSupport> supports =
                  ctx.getBeansOfType(RetryTopicConfigurationSupport.class);
              assertThat(supports).hasSize(1);
              assertThat(supports.values().iterator().next())
                  .isInstanceOf(DwellKafkaRetryAutoConfiguration.class);
              assertThat(ctx).hasSingleBean(DwellKafkaAutoConfiguration.class);
            });
  }
}
