package com.neo.common.kafka;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;


@ConfigurationProperties(prefix = "app.kafka")
public class DwellKafkaProperties {

  /** Packages whose classes consumers may deserialize from JSON. Nothing else is trusted. */
  private List<String> trustedPackages = List.of();

  /** Partitions of a topic that doesn't set its own. */
  private int defaultPartitions = 3;

  /** Replicas of a topic that doesn't set its own. */
  private short defaultReplicas = 1;

  /**
   * Topics created at startup when missing (existing ones are left as they are). Retry and DLT
   * topics of {@code @RetryableTopic} listeners are created by Spring Kafka itself.
   */
  private Map<String, Topic> topics = new LinkedHashMap<>();

  /** The retry policy of {@link DwellRetryableTopic} listeners. */
  private Retry retry = new Retry();

  /**
   * Attempt 1, then retries after {@code delay-ms}, times {@code multiplier} each time, capped at
   * {@code max-delay-ms}; after {@code attempts} the record goes to the DLT. Defaults: 4 attempts,
   * retries after 1 min, 5 min, 25 min. Bound here so a wrong value fails at startup; the defaults
   * must stay equal to {@link DwellRetryableTopic}'s.
   */
  public static class Retry {

    private int attempts = 4;
    private long delayMs = 60_000;
    private double multiplier = 5;
    private long maxDelayMs = 1_800_000;

    public int getAttempts() {
      return attempts;
    }

    public void setAttempts(int attempts) {
      this.attempts = attempts;
    }

    public long getDelayMs() {
      return delayMs;
    }

    public void setDelayMs(long delayMs) {
      this.delayMs = delayMs;
    }

    public double getMultiplier() {
      return multiplier;
    }

    public void setMultiplier(double multiplier) {
      this.multiplier = multiplier;
    }

    public long getMaxDelayMs() {
      return maxDelayMs;
    }

    public void setMaxDelayMs(long maxDelayMs) {
      this.maxDelayMs = maxDelayMs;
    }
  }

  public Retry getRetry() {
    return retry;
  }

  public void setRetry(Retry retry) {
    this.retry = retry;
  }

  public static class Topic {

    private String name;
    private Integer partitions;
    private Short replicas;

    /** Also create {@code <name>.DLT} (only for topics without a {@code @RetryableTopic}). */
    private boolean dlt;

    public String getName() {
      return name;
    }

    public void setName(String name) {
      this.name = name;
    }

    public Integer getPartitions() {
      return partitions;
    }

    public void setPartitions(Integer partitions) {
      this.partitions = partitions;
    }

    public Short getReplicas() {
      return replicas;
    }

    public void setReplicas(Short replicas) {
      this.replicas = replicas;
    }

    public boolean isDlt() {
      return dlt;
    }

    public void setDlt(boolean dlt) {
      this.dlt = dlt;
    }
  }

  public List<String> getTrustedPackages() {
    return trustedPackages;
  }

  public void setTrustedPackages(List<String> trustedPackages) {
    this.trustedPackages = trustedPackages;
  }

  public int getDefaultPartitions() {
    return defaultPartitions;
  }

  public void setDefaultPartitions(int defaultPartitions) {
    this.defaultPartitions = defaultPartitions;
  }

  public short getDefaultReplicas() {
    return defaultReplicas;
  }

  public void setDefaultReplicas(short defaultReplicas) {
    this.defaultReplicas = defaultReplicas;
  }

  public Map<String, Topic> getTopics() {
    return topics;
  }

  public void setTopics(Map<String, Topic> topics) {
    this.topics = topics;
  }
}
