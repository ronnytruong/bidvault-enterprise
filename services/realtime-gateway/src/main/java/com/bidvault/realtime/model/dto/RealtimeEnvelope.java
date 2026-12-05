package com.bidvault.realtime.model.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record RealtimeEnvelope(
        String destination,
        String eventType,
        JsonNode payload
) {
}
