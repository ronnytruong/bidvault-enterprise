package com.bidvault.common.web.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import java.nio.charset.StandardCharsets;

/**
 * Normalizes Debezium EventRouter header placement vs inline JSON event envelopes.
 */
public final class OutboxMessageExtractor {

    private OutboxMessageExtractor() {
    }

    public static JsonNode parsePayload(ObjectMapper mapper, String rawValue) {
        try {
            JsonNode root = mapper.readTree(rawValue);
            if (root != null && root.has("payload") && root.has("schema")) {
                JsonNode inner = root.get("payload");
                if (inner.isTextual()) {
                    return mapper.readTree(inner.asText());
                }
                return inner;
            }
            if (root != null && root.isTextual()) {
                return mapper.readTree(root.asText());
            }
            return root;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid JSON event payload", e);
        }
    }

    public static String extractEventType(ConsumerRecord<?, ?> record, JsonNode payload) {
        if (record != null && record.headers() != null) {
            Header header = record.headers().lastHeader("eventType");
            if (header != null && header.value() != null) {
                String value = new String(header.value(), StandardCharsets.UTF_8).trim();
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        if (payload != null && payload.hasNonNull("eventType")) {
            return payload.get("eventType").asText("");
        }
        return "";
    }

    public static java.util.UUID requireUuid(JsonNode node, String field) {
        return java.util.UUID.fromString(requireText(node, field));
    }

    public static String requireText(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            throw new IllegalArgumentException("Missing required field '" + field + "' in event payload");
        }
        String text = node.get(field).asText("").trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Empty required field '" + field + "' in event payload");
        }
        return text;
    }
}
