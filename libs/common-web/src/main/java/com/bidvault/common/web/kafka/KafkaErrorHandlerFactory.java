package com.bidvault.common.web.kafka;

import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Factory creating the SPEC-compliant Kafka consumer retry handler:
 * 3 retries (1s -> 5s -> 15s) followed by routing to {@code <topic>.DLT}.
 */
public final class KafkaErrorHandlerFactory {

    private KafkaErrorHandlerFactory() {
    }

    public static ExponentialBackOffWithMaxRetries createSpecBackOff() {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(3);
        backOff.setInitialInterval(1_000L);
        backOff.setMultiplier(5.0);
        backOff.setMaxInterval(15_000L);
        return backOff;
    }

    public static DefaultErrorHandler createDltErrorHandler(KafkaOperations<?, ?> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(record.topic() + KafkaTopics.DLT_SUFFIX, -1)
        );
        return new DefaultErrorHandler(recoverer, createSpecBackOff());
    }
}
