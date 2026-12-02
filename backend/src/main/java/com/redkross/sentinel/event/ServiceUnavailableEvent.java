package com.redkross.sentinel.event;

import java.time.Instant;
import java.util.UUID;

public record ServiceUnavailableEvent(
        UUID serviceId,
        String serviceName,
        Instant timestamp
) {}
