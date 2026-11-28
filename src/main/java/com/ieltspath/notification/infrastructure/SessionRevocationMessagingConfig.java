package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.user.UserMessaging;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Notification's queue for {@code user.sessions-revoked.v1}, with its retry queue (TTL) and dead-letter queue. */
@Configuration
public class SessionRevocationMessagingConfig {
    public static final String QUEUE = "notification.user-sessions-revoked.v1";
    public static final String RETRY_EXCHANGE = "notification.user-sessions-revoked.retry";
    public static final String RETRY_QUEUE = "notification.user-sessions-revoked.v1.retry";
    public static final String DEAD_LETTER_EXCHANGE = "notification.user-sessions-revoked.dlx";
    public static final String DEAD_LETTER_QUEUE = "notification.user-sessions-revoked.v1.dlq";

    @Bean
    Declarables notificationUserSessionsRevokedTopology(
            @Value("${notification.messaging.retry-delay-ms:30000}") long retryDelayMs) {
        TopicExchange events = new TopicExchange(UserMessaging.EXCHANGE, true, false);
        DirectExchange retry = new DirectExchange(RETRY_EXCHANGE, true, false);
        DirectExchange deadLetter = new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
        Queue main = QueueBuilder.durable(QUEUE)
                .deadLetterExchange(RETRY_EXCHANGE).deadLetterRoutingKey(RETRY_QUEUE).build();
        Queue retryQueue = QueueBuilder.durable(RETRY_QUEUE).ttl((int) retryDelayMs)
                .deadLetterExchange("").deadLetterRoutingKey(QUEUE).build();
        Queue parked = QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
        Binding mainBinding = BindingBuilder.bind(main).to(events).with(UserMessaging.USER_SESSIONS_REVOKED_ROUTING_KEY);
        Binding retryBinding = BindingBuilder.bind(retryQueue).to(retry).with(RETRY_QUEUE);
        Binding parkedBinding = BindingBuilder.bind(parked).to(deadLetter).with(DEAD_LETTER_QUEUE);
        return new Declarables(events, retry, deadLetter, main, retryQueue, parked, mainBinding, retryBinding,
                parkedBinding);
    }
}
