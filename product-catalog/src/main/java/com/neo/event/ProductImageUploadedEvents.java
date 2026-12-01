package com.neo.event;

import java.util.UUID;

public record ProductImageUploadedEvents(UUID productImageId, UUID productId, String objectName) {}
