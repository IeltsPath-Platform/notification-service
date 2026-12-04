package com.ieltspath.notification.infrastructure;

import org.springframework.amqp.core.Declarables;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnExpression(LearningMailGate.EXPRESSION)
public class LearningMailMessagingConfig {
    @Bean Declarables learningMailTopology() { return LearningMailTopology.declarables(); }

}
