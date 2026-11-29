package com.neo.common.kafka;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.retry.annotation.Backoff;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@RetryableTopic(
    attempts = "${app.kafka.retry.attempts:4}",
    backoff =
        @Backoff(
            delayExpression = "${app.kafka.retry.delay-ms:60000}",
            multiplierExpression = "${app.kafka.retry.multiplier:5}",
            maxDelayExpression = "${app.kafka.retry.max-delay-ms:1800000}"),
    retryTopicSuffix = "-retry",
    dltTopicSuffix = ".DLT",
    topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
    // A failing DLT handler is logged and the record committed: dead letters never loop
    dltStrategy = DltStrategy.FAIL_ON_ERROR,
    numPartitions = "${app.kafka.default-partitions:3}",
    replicationFactor = "${app.kafka.default-replicas:1}")
public @interface DwellRetryableTopic {}
