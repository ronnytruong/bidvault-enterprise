package com.bidvault.realtime.config;

import com.bidvault.realtime.service.RedisBroadcastSubscriber;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
public class RedisPubSubConfig {

    @Bean
    public ChannelTopic realtimeBroadcastTopic(
            @Value("${bidvault.realtime.pubsub-channel:bidvault:realtime:broadcast}") String channel
    ) {
        return new ChannelTopic(channel);
    }

    @Bean
    @ConditionalOnBean(RedisConnectionFactory.class)
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            RedisBroadcastSubscriber subscriber,
            ChannelTopic realtimeBroadcastTopic
    ) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, realtimeBroadcastTopic);
        return container;
    }
}
