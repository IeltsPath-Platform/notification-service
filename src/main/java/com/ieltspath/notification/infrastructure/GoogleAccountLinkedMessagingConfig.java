package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.messaging.MessageRetry;
import com.ieltspath.events.user.GoogleAccountLinkedTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GoogleAccountLinkedMessagingConfig {
    public static final String CONTAINER_FACTORY = ListenerContainerConfig.CONTAINER_FACTORY;
    public static final String RETRY = "googleAccountLinkedRetry";

    @Bean Declarables googleAccountLinkedTopology() { return GoogleAccountLinkedTopology.declarables(); }

    @Bean(RETRY)
    MessageRetry googleAccountLinkedRetry(RabbitTemplate rabbitTemplate) {
        return new MessageRetry(rabbitTemplate, GoogleAccountLinkedTopology.RETRY_QUEUE, GoogleAccountLinkedTopology.MAX_RETRIES);
    }
}
