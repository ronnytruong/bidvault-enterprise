package com.bidvault.aifraud.dlq.service;

import com.bidvault.aifraud.dlq.model.entity.DlqMessageEntity;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import com.bidvault.aifraud.dlq.repository.DlqMessageRepository;
import com.bidvault.common.web.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class DlqCollectorConsumer {

    private final DlqMessageRepository dlqRepository;
    private final ObjectMapper objectMapper;

    @KafkaListener(topicPattern = ".*\\.DLT", groupId = "ai-fraud-dlq-collector")
    public void onDeadLetter(ConsumerRecord<String, String> record) {
        String dltTopic = record.topic();
        String fallbackOriginal = dltTopic.endsWith(KafkaTopics.DLT_SUFFIX)
                ? dltTopic.substring(0, dltTopic.length() - KafkaTopics.DLT_SUFFIX.length())
                : dltTopic;

        DlqMessageEntity entity = new DlqMessageEntity();
        entity.setOriginalTopic(readStringHeader(record, KafkaHeaders.DLT_ORIGINAL_TOPIC, fallbackOriginal));
        entity.setDltTopic(dltTopic);
        entity.setPartitionId(readIntHeader(record, KafkaHeaders.DLT_ORIGINAL_PARTITION, record.partition()));
        entity.setOffsetId(readLongHeader(record, KafkaHeaders.DLT_ORIGINAL_OFFSET, record.offset()));
        entity.setMessageKey(record.key());
        entity.setPayload(normalizeJsonPayload(record.value()));
        entity.setExceptionMessage(readStringHeader(record, KafkaHeaders.DLT_EXCEPTION_MESSAGE, null));
        entity.setStackTrace(readStringHeader(record, KafkaHeaders.DLT_EXCEPTION_STACKTRACE, null));
        entity.setStatus(DlqMessageStatus.PENDING);

        dlqRepository.save(entity);
    }

    private String normalizeJsonPayload(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return "{}";
        }
        try {
            objectMapper.readTree(rawValue);
            return rawValue;
        } catch (Exception ex) {
            try {
                return objectMapper.writeValueAsString(Map.of("rawPayload", rawValue));
            } catch (Exception nested) {
                return "{}";
            }
        }
    }

    private static String readStringHeader(ConsumerRecord<?, ?> record, String key, String fallback) {
        Header header = record.headers().lastHeader(key);
        if (header == null || header.value() == null) {
            return fallback;
        }
        String text = new String(header.value(), StandardCharsets.UTF_8);
        return text.isBlank() ? fallback : text;
    }

    private static int readIntHeader(ConsumerRecord<?, ?> record, String key, int fallback) {
        Header header = record.headers().lastHeader(key);
        if (header == null || header.value() == null || header.value().length != 4) {
            return fallback;
        }
        return ByteBuffer.wrap(header.value()).getInt();
    }

    private static long readLongHeader(ConsumerRecord<?, ?> record, String key, long fallback) {
        Header header = record.headers().lastHeader(key);
        if (header == null || header.value() == null || header.value().length != 8) {
            return fallback;
        }
        return ByteBuffer.wrap(header.value()).getLong();
    }
}
