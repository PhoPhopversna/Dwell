package com.neo.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.event.ImageEvents;
import com.neo.event.ProductImageDeletedEvents;
import com.neo.event.ProductImageUploadedEvents;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ImageEventsTest {

  private final OutboxPublisher outbox = mock(OutboxPublisher.class);

  private static DwellKafkaProperties topics(String... keyNamePairs) {
    DwellKafkaProperties props = new DwellKafkaProperties();
    Map<String, DwellKafkaProperties.Topic> map = new java.util.HashMap<>();
    for (int i = 0; i < keyNamePairs.length; i += 2) {
      DwellKafkaProperties.Topic t = new DwellKafkaProperties.Topic();
      t.setName(keyNamePairs[i + 1]);
      map.put(keyNamePairs[i], t);
    }
    props.setTopics(map);
    return props;
  }

  private final ImageEvents events =
      new ImageEvents(
          outbox, topics("image-uploaded", "uploaded-topic", "image-deleted", "deleted-topic"));

  @Test
  void eachEventGoesToItsTopicKeyedByTheImageId() {
    UUID image = UUID.randomUUID();
    UUID product = UUID.randomUUID();
    var uploaded = new ProductImageUploadedEvents(image, product, "a.png");
    var deleted = new ProductImageDeletedEvents(image, product, "a.png", "thumb-a.png");

    events.uploaded(uploaded);
    events.deleted(deleted);

    verify(outbox).publish("uploaded-topic", image.toString(), uploaded);
    verify(outbox).publish("deleted-topic", image.toString(), deleted);
  }

  @Test
  void aMissingTopicStopsStartup() {
    assertThatThrownBy(() -> new ImageEvents(outbox, topics("image-uploaded", "uploaded-topic")))
        .hasMessage("app.kafka.topics.image-deleted.name is not set");
  }
}
