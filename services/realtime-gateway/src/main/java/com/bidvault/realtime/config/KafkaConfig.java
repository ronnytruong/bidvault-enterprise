package com.bidvault.realtime.config;

import com.bidvault.common.web.kafka.KafkaErrorHandlerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DefaultErrorHandler;

@Configuration
public class KafkaConfig {

    @Bean
    @ConditionalOnBean(KafkaOperations.class)
    public DefaultErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafkaTemplate) {
        return KafkaErrorHandlerFactory.createDltErrorHandler(kafkaTemplate);
    }
}
