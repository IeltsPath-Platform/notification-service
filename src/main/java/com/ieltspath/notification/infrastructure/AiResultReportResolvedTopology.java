package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.events.messaging.RetryTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.TopicExchange;

/**
 * Inbox queue for the examiner's answer to a learner's AI result report. Learning declares only the exchange; Notification
 * owns the queue, its retry queue and its dead-letter queue. The email has its own queue in {@link LearningMailTopology}.
 */
public final class AiResultReportResolvedTopology {
    public static final String QUEUE = "notification.ai-result-report-resolved.v1";
    public static final String RETRY_QUEUE = QUEUE + ".retry";
    public static final String DLQ = QUEUE + ".dlq";
    public static final String DLX = QUEUE + ".dlx";
    public static final int MAX_RETRIES = 5;
    public static final long RETRY_DELAY_MS = 30_000L;

    private AiResultReportResolvedTopology() { }

    public static Declarables declarables() {
        return new Declarables(RetryTopology.of(
                new RetryTopology.Names(QUEUE, RETRY_QUEUE, DLQ, DLX), RETRY_DELAY_MS,
                new TopicExchange(LearningMessaging.EXCHANGE, true, false),
                LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY).getDeclarables());
    }
}
