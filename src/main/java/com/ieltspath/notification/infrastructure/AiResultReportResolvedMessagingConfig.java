package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.messaging.MessageRetry;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiResultReportResolvedMessagingConfig {
    public static final String CONTAINER_FACTORY = ListenerContainerConfig.CONTAINER_FACTORY;
    public static final String RETRY = "aiResultReportResolvedRetry";

    @Bean Declarables aiResultReportResolvedTopology() { return AiResultReportResolvedTopology.declarables(); }

    @Bean(RETRY)
    MessageRetry aiResultReportResolvedRetry(RabbitTemplate rabbitTemplate) {
        return new MessageRetry(rabbitTemplate, AiResultReportResolvedTopology.RETRY_QUEUE,
                AiResultReportResolvedTopology.MAX_RETRIES);
    }
}
