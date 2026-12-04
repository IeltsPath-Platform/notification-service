package com.ieltspath.notification.infrastructure;

import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The listener container factory shared by the consumers that fail a message to its retry queue themselves: a message
 * they reject is not put back on the queue. The Community consumer has its own factory (manual acknowledgement).
 */
@Configuration
public class ListenerContainerConfig {
    public static final String CONTAINER_FACTORY = "notificationListenerContainerFactory";

    @Bean(CONTAINER_FACTORY)
    SimpleRabbitListenerContainerFactory notificationListenerContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}
