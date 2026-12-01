package com.neo.common.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DwellKafkaPropertiesTest {

  private final DwellKafkaProperties props = new DwellKafkaProperties();

  @Test
  void aTopicIsLookedUpByItsKey() {
    DwellKafkaProperties.Topic uploaded = new DwellKafkaProperties.Topic();
    uploaded.setName("product-image-uploaded");
    props.setTopics(Map.of("image-uploaded", uploaded));

    assertThat(props.topic("image-uploaded")).isEqualTo("product-image-uploaded");
  }

  @Test
  void aMissingOrNamelessTopicFailsWithTheKeyToSet() {
    props.setTopics(Map.of("nameless", new DwellKafkaProperties.Topic()));

    assertThatThrownBy(() -> props.topic("image-deleted"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("app.kafka.topics.image-deleted.name is not set");
    assertThatThrownBy(() -> props.topic("nameless"))
        .hasMessage("app.kafka.topics.nameless.name is not set");
  }
}
