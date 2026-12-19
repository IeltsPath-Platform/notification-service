package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.access.SubscriptionGrantedV1;
import com.ieltspath.events.assessment.AssessmentCompletedV2;
import com.ieltspath.events.assessment.GradingCompletedV1;
import com.ieltspath.events.assessment.GradingDueSoonV1;
import com.ieltspath.events.assessment.GradingOverdueV1;
import com.ieltspath.events.assessment.GradingRequestedV1;
import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.events.messaging.MessageRetry;
import com.ieltspath.events.user.UserEmailVerificationStateV1;
import com.ieltspath.notification.application.LearningMailUseCase;
import com.ieltspath.notification.application.ResultReadyCopy;
import com.ieltspath.notification.application.ResultReadyRule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Feeds the learning and billing mails. A payload that cannot be read or breaks its contract is refused and dead-lettered;
 * any other failure goes to the queue's retry route. Results are sent once per source event id.
 */
@Component
@ConditionalOnExpression(LearningMailGate.EXPRESSION)
public class LearningMailListener {
    private static final Logger log = LoggerFactory.getLogger(LearningMailListener.class);

    private final ObjectMapper mapper;
    private final LearningMailUseCase mail;
    private final com.ieltspath.notification.application.AiReportDigestUseCase aiReports;
    private final Map<String, MessageRetry> retries = new HashMap<>();

    public LearningMailListener(ObjectMapper mapper, LearningMailUseCase mail,
                                com.ieltspath.notification.application.AiReportDigestUseCase aiReports,
                                RabbitTemplate rabbitTemplate) {
        this.mapper = mapper;
        this.mail = mail;
        this.aiReports = aiReports;
        for (String queue : LearningMailTopology.QUEUES) {
            retries.put(queue, new MessageRetry(rabbitTemplate, queue + ".retry", LearningMailTopology.MAX_RETRIES));
        }
    }

    @RabbitListener(queues = LearningMailTopology.CONTACT_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onUserContact(Message message) {
        var event = parse(message, UserEmailVerificationStateV1.class);
        settle(message, LearningMailTopology.CONTACT_QUEUE, () -> mail.recordContact(event));
    }

    @RabbitListener(queues = LearningMailTopology.GRADING_COMPLETED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onGradingCompleted(Message message) {
        var event = parse(message, GradingCompletedV1.class);
        settle(message, LearningMailTopology.GRADING_COMPLETED_QUEUE,
                () -> mail.gradingCompleted(event.eventId(), event.learnerId(), event.gradingJobId()));
    }

    @RabbitListener(queues = LearningMailTopology.GRADING_OVERDUE_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onGradingOverdue(Message message) {
        var event = parse(message, GradingOverdueV1.class);
        settle(message, LearningMailTopology.GRADING_OVERDUE_QUEUE,
                () -> mail.gradingOverdue(event.eventId(), event.learnerId(), event.gradingJobId()));
    }

    @RabbitListener(queues = LearningMailTopology.GRADING_DUE_SOON_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onGradingDueSoon(Message message) {
        var event = parse(message, GradingDueSoonV1.class);
        settle(message, LearningMailTopology.GRADING_DUE_SOON_QUEUE,
                () -> mail.examinerDueSoon(event.eventId(), event.examinerId()));
    }

    @RabbitListener(queues = LearningMailTopology.GRADING_REQUESTED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onGradingRequested(Message message) {
        var event = parse(message, GradingRequestedV1.class);
        settle(message, LearningMailTopology.GRADING_REQUESTED_QUEUE,
                () -> mail.examinerNewJob(event.gradingJobId(), event.examinerId(), event.occurredAt()));
    }

    /** Mails the learner once a result is ready, by the same rule as the inbox notice ({@link ResultReadyRule}). */
    @RabbitListener(queues = LearningMailTopology.ASSESSMENT_COMPLETED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onAssessmentCompleted(Message message) {
        var event = parse(message, AssessmentCompletedV2.class);
        var data = event.data();
        if (data == null || data.userId() == null || !ResultReadyRule.announces(data)) return;
        settle(message, LearningMailTopology.ASSESSMENT_COMPLETED_QUEUE,
                () -> mail.resultReady(event.eventId(), data.userId(), ResultReadyRule.resultPath(data),
                        ResultReadyCopy.of(data).body()));
    }

    @RabbitListener(queues = LearningMailTopology.SUBSCRIPTION_GRANTED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onSubscriptionGranted(Message message) {
        var event = parse(message, SubscriptionGrantedV1.class);
        settle(message, LearningMailTopology.SUBSCRIPTION_GRANTED_QUEUE,
                () -> mail.subscriptionGranted(event.eventId(), event.userId(), event.endsAt()));
    }

    /**
     * The event carries the examiner's note, so a failure is logged by type only, never with the payload. The inbox
     * consumer refuses an event whose message id is not its event id or whose routing key is not the event's, so this one
     * does too: a learner is not mailed about an event the inbox rejected.
     */
    @RabbitListener(queues = LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onAiResultReportResolved(Message message) {
        var event = parse(message, AiResultReportResolvedV1.class);
        var properties = message.getMessageProperties();
        if (event.eventId() == null || !event.eventId().toString().equals(properties.getMessageId())
                || !LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY.equals(properties.getReceivedRoutingKey())) {
            throw new AmqpRejectAndDontRequeueException("AI result report resolved event breaks its contract");
        }
        settle(message, LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE, () -> {
            // Closed first: a decided report must leave the examiners' digest even if the learner's mail fails.
            aiReports.reportResolved(event.reportId(), event.resolvedAt());
            mail.aiResultReportResolved(event);
        });
    }

    /** A new report waits for the examiners' next digest. The event carries no learner note. */
    @RabbitListener(queues = LearningMailTopology.AI_RESULT_REPORT_CREATED_QUEUE, containerFactory = LearningMailTopology.CONTAINER_FACTORY)
    public void onAiResultReportCreated(Message message) {
        var event = parse(message, com.ieltspath.events.learning.AiResultReportCreatedV1.class);
        var properties = message.getMessageProperties();
        if (event.eventId() == null || !event.eventId().toString().equals(properties.getMessageId())
                || !LearningMessaging.AI_RESULT_REPORT_CREATED_ROUTING_KEY.equals(properties.getReceivedRoutingKey())) {
            throw new AmqpRejectAndDontRequeueException("AI result report created event breaks its contract");
        }
        settle(message, LearningMailTopology.AI_RESULT_REPORT_CREATED_QUEUE, () -> aiReports.reportCreated(event));
    }

    private <T> T parse(Message message, Class<T> type) {
        try {
            return mapper.readValue(message.getBody(), type);
        } catch (IOException | RuntimeException malformed) {
            throw new AmqpRejectAndDontRequeueException("Unreadable " + type.getSimpleName(), malformed);
        }
    }

    private void settle(Message message, String queue, Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException invalidContract) {
            throw new AmqpRejectAndDontRequeueException("Event breaks its contract on " + queue, invalidContract);
        } catch (RuntimeException temporary) {
            log.warn("Learning mail will be retried queue={} errorType={}", queue, temporary.getClass().getSimpleName());
            retries.get(queue).retryLater(message, temporary);
        }
    }
}
