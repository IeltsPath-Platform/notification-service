package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.assessment.GradingPoolWaitingTopology;
import com.ieltspath.events.assessment.GradingPoolWaitingV1;
import com.ieltspath.events.messaging.MessageRetry;
import com.ieltspath.notification.application.GradingPoolWaitingUseCase;
import com.ieltspath.notification.application.LearningMailUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Component
public class GradingPoolWaitingListener {
    private static final Logger log = LoggerFactory.getLogger(GradingPoolWaitingListener.class);
    private final ObjectMapper json;
    private final ObjectProvider<LearningMailUseCase> mail;
    private final GradingPoolWaitingUseCase digest;
    private final MessageRetry retry;

    public GradingPoolWaitingListener(ObjectMapper json, ObjectProvider<LearningMailUseCase> mail,
            GradingPoolWaitingUseCase digest, @Qualifier("gradingPoolWaitingRetry") MessageRetry retry) {
        this.json = json;
        this.mail = mail;
        this.digest = digest;
        this.retry = retry;
    }

    @RabbitListener(queues = GradingPoolWaitingTopology.QUEUE,
            containerFactory = ListenerContainerConfig.CONTAINER_FACTORY)
    public void onGradingPoolWaiting(Message message) {
        GradingPoolWaitingV1 event;
        try {
            event = json.readValue(message.getBody(), GradingPoolWaitingV1.class);
            validate(event, message);
        } catch (IOException | RuntimeException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid grading pool digest", invalid);
        }
        try {
            LearningMailUseCase sender = mail.getIfAvailable();
            if (sender != null) digest.execute(event, sender);
        } catch (RuntimeException failure) {
            log.warn("Grading pool digest will be retried errorType={}", failure.getClass().getSimpleName());
            retry.retryLater(message, failure);
        }
    }

    private static void validate(GradingPoolWaitingV1 event, Message message) {
        var properties = message.getMessageProperties();
        if (event == null || event.eventId() == null || event.occurredAt() == null
                || !GradingPoolWaitingV1.EVENT_TYPE.equals(event.eventType())
                || !event.eventId().toString().equals(properties.getMessageId())
                || !GradingPoolWaitingV1.EVENT_TYPE.equals(properties.getReceivedRoutingKey())
                || event.waitingCount() <= 0 || event.newCount() < 0 || event.overdueCount() < 0
                || event.newCount() > event.waitingCount() || event.overdueCount() > event.waitingCount()
                || (event.newCount() == 0 && event.overdueCount() == 0)) {
            throw new IllegalArgumentException("Invalid grading pool counts or envelope");
        }
        String expected = event.newCount() > 0 ? "hour:" + event.occurredAt().truncatedTo(ChronoUnit.HOURS)
                : "day:" + LocalDate.ofInstant(event.occurredAt(), ZoneId.of("Asia/Ho_Chi_Minh"));
        if (!expected.equals(event.periodKey())) throw new IllegalArgumentException("Invalid grading pool period");
    }
}
