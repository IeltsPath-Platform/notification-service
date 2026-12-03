package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.assessment.AssessmentMessaging;
import com.ieltspath.events.assessment.GradingExpiryTopology;
import com.ieltspath.events.messaging.MessageRetry;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topology of the queue that carries "this review was closed" notices from Assessment. A message the
 * consumer refuses is dead-lettered to {@link GradingExpiryTopology#DLQ}; a failure that may pass is parked on the retry
 * queue and returns after {@link GradingExpiryTopology#RETRY_DELAY_MS}.
 */
@Configuration
public class GradingExpiryMessagingConfig {
    public static final String CONTAINER_FACTORY = "gradingExpiryListenerContainerFactory";

    /** Built by the shared helper, so it is identical to the declaration Assessment makes of the same queue. */
    @Bean
    Declarables gradingExpiryTopology() {
        return GradingExpiryTopology.declarables(AssessmentMessaging.EXCHANGE);
    }

    /** A refused message is dead-lettered, never put back on the queue where it would be redelivered at once. */
    @Bean(CONTAINER_FACTORY)
    SimpleRabbitListenerContainerFactory gradingExpiryListenerContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }

    @Bean
    MessageRetry gradingExpiryRetry(RabbitTemplate rabbitTemplate) {
        return new MessageRetry(rabbitTemplate, GradingExpiryTopology.RETRY_QUEUE, GradingExpiryTopology.MAX_RETRIES);
    }
}
