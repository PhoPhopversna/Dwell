package com.neo.event;

import com.neo.common.kafka.DwellKafkaProperties;
import com.neo.service.OutboxPublisher;
import org.springframework.stereotype.Component;

/** The only place that knows each image event's topic and key; call it inside the transaction. */
@Component
public class ImageEvents {

  private final OutboxPublisher outbox;
  private final String uploadedTopic;
  private final String deletedTopic;

  public ImageEvents(OutboxPublisher outbox, DwellKafkaProperties kafka) {
    this.outbox = outbox;
    this.uploadedTopic = kafka.topic("image-uploaded");
    this.deletedTopic = kafka.topic("image-deleted");
  }

  public void uploaded(ProductImageUploadedEvents event) {
    outbox.publish(uploadedTopic, event.productImageId().toString(), event);
  }

  public void deleted(ProductImageDeletedEvents event) {
    outbox.publish(deletedTopic, event.productImageId().toString(), event);
  }
}
