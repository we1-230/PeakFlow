package com.zhou.peakflow.config;

import com.zhou.peakflow.config.support.ResilientRocketMQContainerRegistrar;
import org.apache.rocketmq.spring.autoconfigure.RocketMQProperties;
import org.apache.rocketmq.spring.support.RocketMQMessageConverter;
import org.apache.rocketmq.spring.support.RocketMQMessageListenerContainerRegistrar;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

@Configuration
public class ResilientRocketMQConsumerConfig {
    @Bean
    public RocketMQMessageListenerContainerRegistrar rocketMQMessageListenerContainerRegistrar(
            RocketMQMessageConverter messageConverter,
            ConfigurableEnvironment environment,
            RocketMQProperties properties) {
        return new ResilientRocketMQContainerRegistrar(messageConverter, environment, properties);
    }
}
