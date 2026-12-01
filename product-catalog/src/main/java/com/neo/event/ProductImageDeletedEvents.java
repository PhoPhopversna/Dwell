package com.neo.event;

import java.util.UUID;

public record ProductImageDeletedEvents(
    UUID productImageId, UUID productId, String objectName, String thumbnailObjectName) {}
