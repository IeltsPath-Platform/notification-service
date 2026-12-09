package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.assessment.AssessmentMessaging;
import com.ieltspath.events.assessment.GradingPoolWaitingTopology;
import com.ieltspath.events.messaging.MessageRetry;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Always declares and consumes the queue, including when mail is disabled. */
@Configuration
public class GradingPoolWaitingMessagingConfig {
    @Bean
    Declarables gradingPoolWaitingTopology() {
        return GradingPoolWaitingTopology.declarables(AssessmentMessaging.EXCHANGE);
    }

    @Bean
    MessageRetry gradingPoolWaitingRetry(RabbitTemplate rabbit) {
        return new MessageRetry(rabbit, GradingPoolWaitingTopology.RETRY_QUEUE, GradingPoolWaitingTopology.MAX_RETRIES);
    }
}
